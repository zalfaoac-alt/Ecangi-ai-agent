package org.ecangi.agent.iaaa.improve

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardOpenOption
import java.nio.file.StandardCopyOption
import org.ecangi.agent.iaaa.StorageRecovery

private const val SNAPSHOT_BYTES = 8388608
private const val ARCHIVE_BYTES = 33554432L
private const val LEDGER_LIMIT = 10000
private const val HEAD_LENGTH = 64
private const val PUBLICATION_LOCK = ".publish.lock"

/** Separate trusted anchor authority must supply durable authenticated compare-and-set (not part of candidate data). */
internal interface HistoryAnchorAuthority {
    fun read(): ImprovementHistory.Anchor?
    fun seal(expected: ImprovementHistory.Anchor?, next: ImprovementHistory.Anchor): Boolean
}

/**
 * Isolated synthetic/evidence-only archive. Never stores prompts, memory, credentials or approval proof.
 * Snapshot first, fsync, then independently seal the anchor; interruption before sealing leaves the last
 * accepted snapshot readable. Never repair from untrusted local bytes. No production wiring.
 */
internal class AnchoredFileJournal(
    private val directory: File, private val authority: HistoryAnchorAuthority
) : HistoryJournal {
    private val root = directory.toPath()
    private val publicationLock = root.resolve(PUBLICATION_LOCK)
    private val maxBytes = SNAPSHOT_BYTES
    private val maxArchiveBytes = ARCHIVE_BYTES

    /** Explicit pristine bootstrap only. An absent anchor with any existing archive file is not pristine. */
    @Synchronized
    fun initialize(initial: ImprovementHistory): Boolean = safely {
        val pristine = isDirectory() && directory.list()?.isNotEmpty() == false
        if (initial.records.size != 1 || authority.read() != null || !pristine) return@safely false
        writeSnapshot(initial) && authority.seal(null, initial.anchor)
    }

    /** The independently sealed genesis proves what may be reconstructed after an interrupted first publish.
     * Never reconstruct a later journal or replace even a damaged existing snapshot. */
    @Synchronized
    fun materializeSealedInitial(initial: ImprovementHistory, publish: ((() -> Unit) -> Boolean)): Boolean = safely {
        val trusted = initial.records.size == 1 && authority.read() == initial.anchor && isDirectory()
        val onlyStaging = directory.list()?.all { name ->
            name.startsWith(".pending-") && name.endsWith(".json") ||
                name == PUBLICATION_LOCK && Files.isRegularFile(publicationLock, LinkOption.NOFOLLOW_LINKS) &&
                Files.size(publicationLock) == 0L
        } == true
        trusted && onlyStaging && writeSnapshot(initial, publish)
    }

    @Synchronized
    override fun read(): HistoryJournal.Snapshot? = try {
        val anchor = authority.read()
        val valid = anchor != null && validHead(anchor.head) && anchor.count in 1..LEDGER_LIMIT
        if (!valid || !isDirectory()) null else readSnapshot(requireNotNull(anchor))
    } catch (_: Exception) { null }

    private fun readSnapshot(anchor: ImprovementHistory.Anchor): HistoryJournal.Snapshot? {
        val file = root.resolve("${anchor.head}.json")
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) ||
            Files.size(file) !in 1..maxBytes.toLong()) return null
        val raw = JSONObject(String(Files.readAllBytes(file), Charsets.UTF_8))
        val rows = raw.getJSONArray("records")
        return if (raw.getInt("schema") != 1 || rows.length() != anchor.count) null else {
            val records = List(rows.length()) { decode(rows.getJSONObject(it)) }
            ImprovementHistory.restore(records, anchor)?.let { HistoryJournal.Snapshot(it.records, it.anchor) }
        }
    }

    @Synchronized
    override fun append(expected: ImprovementHistory.Anchor, next: ImprovementHistory): Boolean = safely {
        val current = read() ?: return@safely false
        val appendOnly = next.records.size == current.records.size + 1 &&
            next.records.dropLast(1) == current.records
        if (current.anchor != expected || !appendOnly ||
            ImprovementHistory.restore(next.records, next.anchor) == null) {
            return@safely false
        }
        writeSnapshot(next) && authority.seal(expected, next.anchor)
    }

    private fun isDirectory(): Boolean = Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS)


    private fun writeSnapshot(history: ImprovementHistory, publish: ((() -> Unit) -> Boolean) = { step -> step(); true }): Boolean {
        val target = root.resolve("${history.anchor.head}.json")
        val array = JSONArray()
        history.records.forEach { array.put(encode(it)) }
        val bytes = JSONObject().put("schema", 1).put("records", array).toString().toByteArray(Charsets.UTF_8)
        val occupied = directory.listFiles()?.sumOf { it.length() }
        return when {
            bytes.size > maxBytes -> false
            Files.exists(target, LinkOption.NOFOLLOW_LINKS) -> sameFile(target, bytes)
            occupied == null || occupied > maxArchiveBytes - bytes.size -> false
            else -> storeSnapshot(target, bytes, publish)
        }
    }

    private fun sameFile(path: java.nio.file.Path, bytes: ByteArray): Boolean =
        Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) && Files.size(path) == bytes.size.toLong() &&
            Files.readAllBytes(path).contentEquals(bytes)

    private fun storeSnapshot(target: java.nio.file.Path, bytes: ByteArray, publish: ((() -> Unit) -> Boolean)): Boolean {
        val temporary = Files.createTempFile(root, ".pending-", ".json")
        return try {
            FileOutputStream(temporary.toFile()).use { it.write(bytes); it.fd.sync() }
            publishLocked(target, temporary, bytes, publish)
        } finally {
            Files.deleteIfExists(temporary)
        }
    }

    /** Android app sandboxes deny hard links. Use a same-directory atomic move under both process and OS locks.
     * The target is immutable: compare an existing file without replacing it, inside the final commit callback.
     * All cooperating writers take this lock; the app-private directory is not an external writable location. */
    private fun publishLocked(target: java.nio.file.Path, temporary: java.nio.file.Path, bytes: ByteArray,
                              publish: ((() -> Unit) -> Boolean)): Boolean =
        synchronized(StorageRecovery.lockOf(publicationLock.toFile())) {
            if (!isDirectory()) false else FileChannel.open(publicationLock, StandardOpenOption.CREATE,
                StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS).use { channel ->
                val lease = channel.tryLock() ?: return@use false
                lease.use {
                    var moved = false
                    val permitted = publish {
                        val occupied = directory.listFiles()?.sumOf { it.length() }
                        moved = when {
                            Files.exists(target, LinkOption.NOFOLLOW_LINKS) -> sameFile(target, bytes)
                            occupied == null || occupied > maxArchiveBytes -> false
                            else -> {
                                Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE)
                                true
                            }
                        }
                    }
                    if (moved) FileChannel.open(root, StandardOpenOption.READ).use { it.force(true) }
                    permitted && moved
                }
            }
        }

}

private fun encode(row: ImprovementHistory.Entry): JSONObject = JSONObject()
    .put("kind", row.kind.name).put("parent", row.parent).put("timestamp", row.timestamp)
    .put("settings", row.settings?.let { JSONObject(it.fields()) } ?: JSONObject.NULL)
    .put("evidence", row.evidence).put("actor", row.actor).put("target", row.target).put("hash", row.hash)
    .apply { row.trainingManifest?.let { put("trainingManifest", it) } }

private fun decode(row: JSONObject): ImprovementHistory.Entry {
    val settings = if (row.isNull("settings")) null else {
        val s = row.getJSONObject("settings")
        val fields = s.keys().asSequence().associateWith { key ->
            val value = s.get(key)
            require(value is Int)
            value
        }
        requireNotNull(StrategySettings.parse(fields))
    }
    return ImprovementHistory.Entry(ImprovementHistory.Kind.valueOf(row.getString("kind")), row.getString("parent"),
        row.getLong("timestamp"), settings, row.getString("evidence"), row.getString("actor"),
        row.getString("target"), row.getString("hash"),
        if (row.has("trainingManifest")) row.getString("trainingManifest") else null)
}

private fun safely(operation: () -> Boolean): Boolean = try { operation() } catch (_: Exception) { false }

private fun validHead(head: String): Boolean =
    head.length == HEAD_LENGTH && head.all { it in '0'..'9' || it in 'a'..'f' }
