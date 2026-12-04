package org.ecangi.agent.iaaa.deepmemory

import org.json.JSONObject
import org.json.JSONTokener
import java.io.File
import java.io.FileOutputStream
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.nio.file.StandardOpenOption.READ
import java.nio.file.attribute.BasicFileAttributes
import java.util.Base64

/**
 * Local redo journal for one prepared memory restore. Callers must hold their shared visibility gate
 * across preparation, commit, normal store access, and startup recovery. A durable intent commits the
 * exact after-images, never replays merge logic. No backup provider, model or external IO is involved.
 */
internal object MemoryRestoreJournal {
    private const val JOURNAL_NAME = ".eagle-memory-restore-v1"
    private const val FORMAT = "eagle-local-memory-restore"
    private const val VERSION = 1
    private const val MAX_STORE = 16 * 1024 * 1024
    private const val MAX_TOTAL = 24 * 1024 * 1024
    private const val MAX_JOURNAL = (MAX_TOTAL / 3 * 4) + 4096
    // Reserve room for each store's normal schema envelope, AES framing, and canonical serialization.
    internal fun portableBackupFits(utf8Bytes: Int): Boolean = utf8Bytes in 1..(MAX_STORE - 2 * 1024 * 1024)
    private val lock = Any()
    private val stores = listOf("deepmemory/facts.json", "deepmemory/summaries.json", "chat_sessions.json", "projects.json")
    private val allowedStores = stores.toSet()
    private val b64 = Base64.getEncoder()
    private val bytes = Base64.getDecoder()

    internal enum class Boundary { BEFORE_INTENT, INTENT_DURABLE, AFTER_INSTALL, AFTER_INVALIDATE }

    internal class PendingRecovery : SecureJson.Damaged("Memory restore is pending; storage is unavailable until recovered.")

    fun requireNoPending(root: File) = synchronized(lock) {
        if (attributes(journal(root)) != null) throw PendingRecovery()
    }

    fun commit(root: File, sealedAfter: Map<String, ByteArray>, invalidate: () -> Unit = {}) {
        CheckedTransaction().commit(root, sealedAfter, invalidate)
    }

    fun recover(root: File, invalidate: () -> Unit = {}): Boolean =
        CheckedTransaction().recover(root, invalidate)

    /** Identical production transaction with optional deterministic fault boundaries for JVM tests. */
    internal class CheckedTransaction(private val checkpoint: (Boundary, String?) -> Unit = { _, _ -> }) {
        fun commit(root: File, sealedAfter: Map<String, ByteArray>, invalidate: () -> Unit = {}) = synchronized(lock) {
            requireNoPending(root)
            validate(sealedAfter)
            val entries = stores.filter { it in sealedAfter }.associateWith { sealedAfter.getValue(it).copyOf() }
            validate(entries)
            // Validate paths before publishing an irrevocable intent. No original store is changed here.
            entries.keys.forEach { id -> companionPaths(id, writablePath(root, id)).forEach(::validateCompanion) }
            val intent = SecureJson.encode(encode(entries))
            check(intent.size in 1..MAX_JOURNAL) { "Memory restore journal exceeds its size limit." }
            val path = journal(root)
            checkpoint(Boundary.BEFORE_INTENT, null)
            replace(path, intent)
            checkpoint(Boundary.INTENT_DURABLE, null)
            install(root, readJournal(path), invalidate)
        }

        fun recover(root: File, invalidate: () -> Unit = {}): Boolean = synchronized(lock) {
            val path = journal(root)
            if (attributes(path) == null) return@synchronized false
            install(root, readJournal(path), invalidate)
            true
        }

        private fun install(root: File, after: Map<String, ByteArray>, invalidate: () -> Unit) {
            val targets = after.keys.associateWith { writablePath(root, it) }
            val companions = targets.mapValues { (id, path) ->
                companionPaths(id, path).also { it.forEach(::validateCompanion) }
            }
            after.forEach { (id, expected) ->
                val target = targets.getValue(id)
                ensureParent(target.parent)
                replace(target, expected)
                verify(target, expected)
                // Retiring old automatic rollback files avoids mixing generations after the marker
                // is cleared. The durable redo still exists if closure is interrupted here.
                if (companions.getValue(id).map { Files.deleteIfExists(it) }.any { it }) syncDirectory(target.parent)
                checkpoint(Boundary.AFTER_INSTALL, id)
            }
            invalidate() // Must not re-enter guarded stores. If it fails, keep the pending journal.
            checkpoint(Boundary.AFTER_INVALIDATE, null)
            val path = journal(root)
            Files.delete(path)
            syncDirectory(path.parent)
        }
    }

    private fun validate(entries: Map<String, ByteArray>) {
        require(entries.isNotEmpty() && entries.keys.all { it in allowedStores }) { "Unexpected memory store in restore journal." }
        require(entries.values.all { it.size in 1..MAX_STORE } && entries.values.sumOf { it.size.toLong() } <= MAX_TOTAL) {
            "Memory restore exceeds its size limit."
        }
        if (DeviceKey.onPhone) require(entries.values.all(MemoryCrypto::isSealed)) {
            "Unsealed memory restore payload."
        }
    }

    private fun encode(entries: Map<String, ByteArray>): String =
        JSONObject().put("format", FORMAT).put("version", VERSION).put("entries",
            JSONObject().apply { entries.forEach { (id, data) -> put(id, b64.encodeToString(data)) } }).toString()

    private fun readJournal(path: Path): Map<String, ByteArray> {
        val meta = attributes(path) ?: error("Memory restore journal is missing.")
        check(meta.isRegularFile && meta.size() in 1L..MAX_JOURNAL.toLong()) { "Invalid memory restore journal." }
        val encoded = Files.newInputStream(path, READ, NOFOLLOW_LINKS).use { cappedBytes(it, MAX_JOURNAL) }
        if (DeviceKey.onPhone) check(MemoryCrypto.isSealed(encoded)) { "Unsealed memory restore journal." }
        val tokener = JSONTokener(SecureJson.decode(encoded))
        val root = tokener.nextValue() as? JSONObject ?: error("Invalid memory restore journal.")
        check(tokener.nextClean() == '\u0000' && root.keys().asSequence().toSet() == setOf("format", "version", "entries") &&
            root.opt("format") == FORMAT && root.opt("version") == VERSION
        ) { "Unsupported memory restore journal." }
        val boxed = root.getJSONObject("entries")
        val keys = boxed.keys().asSequence().toSet()
        check(keys.isNotEmpty() && keys.all { it in allowedStores }) { "Unexpected memory store in restore journal." }
        var total = 0L
        val after = stores.filter { boxed.has(it) }.associateWith { id ->
            val value = boxed.get(id) as? String ?: error("Invalid memory restore payload.")
            check(value.length in 4..((MAX_STORE + 2) / 3 * 4)) { "Memory restore payload exceeds its size limit." }
            bytes.decode(value).also { data ->
                total += data.size
                check(total <= MAX_TOTAL && data.size in 1..MAX_STORE) { "Memory restore exceeds its size limit." }
            }
        }
        validate(after)
        return after
    }

    private fun cappedBytes(input: java.io.InputStream, max: Int): ByteArray {
        val buffer = java.io.ByteArrayOutputStream()
        val chunk = ByteArray(16 * 1024)
        while (true) {
            val n = input.read(chunk)
            if (n < 0) break
            check(n <= max - buffer.size()) { "Memory restore journal exceeds its size limit." }
            buffer.write(chunk, 0, n)
        }
        return buffer.toByteArray()
    }

    private fun verify(path: Path, expected: ByteArray) {
        Files.newInputStream(path, READ, NOFOLLOW_LINKS).use { src ->
            var offset = 0
            val buffer = ByteArray(16 * 1024)
            while (true) {
                val size = src.read(buffer)
                if (size < 0) break
                check(size <= expected.size - offset) { "Memory restore write could not be verified." }
                for (i in 0 until size) check(buffer[i] == expected[offset++]) { "Memory restore write could not be verified." }
            }
            check(offset == expected.size) { "Memory restore write could not be verified." }
        }
    }

    private fun companionPaths(id: String, target: Path): List<Path> {
        val suffixes = if (id == "chat_sessions.json") listOf(".bak", ".new", ".prev")
            else listOf(".prev", ".tmp")
        return suffixes.map { target.resolveSibling(target.fileName.toString() + it) }
    }

    private fun validateCompanion(path: Path) {
        val metadata = attributes(path)
        check(metadata == null || metadata.isRegularFile) { "Memory restore companion is not a regular file." }
    }

    private fun journal(root: File): Path = root.canonicalFile.toPath().resolve(JOURNAL_NAME)

    private fun writablePath(root: File, id: String): Path {
        val base = root.canonicalFile.toPath()
        val rootMeta = attributes(base)
        check(rootMeta?.isDirectory == true) { "Memory restore root is unavailable." }
        val target = base.resolve(id)
        val subdir = attributes(target.parent)
        check(subdir == null || subdir.isDirectory) { "Memory restore parent is not a directory." }
        val record = attributes(target)
        check(record == null || record.isRegularFile) { "Memory restore target is not a regular file." }
        return target
    }

    private fun attributes(path: Path): BasicFileAttributes? = try {
        Files.readAttributes(path, BasicFileAttributes::class.java, NOFOLLOW_LINKS)
    } catch (_: NoSuchFileException) { null }

    private fun ensureParent(dir: Path) {
        if (attributes(dir) == null) {
            Files.createDirectory(dir)
            syncDirectory(dir.parent)
        }
    }

    private fun replace(target: Path, contents: ByteArray) {
        val tmp = Files.createTempFile(target.parent, ".eagle-restore-", ".tmp")
        try {
            FileOutputStream(tmp.toFile()).use { out ->
                out.write(contents)
                out.fd.sync()
            }
            Files.move(tmp, target, ATOMIC_MOVE, REPLACE_EXISTING)
            syncDirectory(target.parent)
        } finally {
            Files.deleteIfExists(tmp)
        }
    }

    /** File fsync alone does not make the rename or deletion durable. */
    private fun syncDirectory(dir: Path) {
        if (System.getProperty("java.vm.name") == "Dalvik") {
            val fd = android.system.Os.open(dir.toString(), android.system.OsConstants.O_RDONLY, 0)
            try { android.system.Os.fsync(fd) } finally { android.system.Os.close(fd) }
        } else {
            FileChannel.open(dir, READ).use { it.force(true) }
        }
    }
}
