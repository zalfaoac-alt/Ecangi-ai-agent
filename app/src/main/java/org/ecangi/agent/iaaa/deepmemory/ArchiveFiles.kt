package org.ecangi.agent.iaaa.deepmemory

import org.ecangi.agent.iaaa.StorageRecovery
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.security.SecureRandom
import javax.crypto.SecretKey

/** The plain-file and SQL-text parts of the archive, kept apart from the database driver so they run in plain tests. */
object ArchiveFiles {
    private const val KEY_BYTES = 32

    val SCHEMA = listOf(
        "CREATE TABLE IF NOT EXISTS items(id INTEGER PRIMARY KEY, ref TEXT NOT NULL UNIQUE, text TEXT NOT NULL)",
        "CREATE VIRTUAL TABLE IF NOT EXISTS fts USING fts5(tokens)",
        "CREATE VIRTUAL TABLE IF NOT EXISTS vocab USING fts5vocab(fts, 'row')",
        "CREATE TABLE IF NOT EXISTS marks(session TEXT PRIMARY KEY NOT NULL, upto INTEGER NOT NULL)",
    )

    fun vocabQuery(words: Int): String =
        "SELECT term, doc FROM vocab WHERE term IN (" + List(words) { "?" }.joinToString(",") + ")"

    /** Moves a database (and its side files) out of the way, keeping them for inspection. */
    fun setAside(file: File) {
        val parts = listOf("", "-journal", "-wal", "-shm")
        val now = StorageRecovery.freeTime(file, ".unreadable-", parts = parts)
        parts.map { File(file.path + it) }.filter { it.exists() }
            .forEach { it.renameTo(File(it.path + ".unreadable-$now")) }
    }

    /**
     * A facts database is authoritative, unlike the rebuildable search archive. An existing sealed key or
     * evidence of a database must never be rotated, even if the device key is temporarily unavailable.
     */
    @Synchronized internal fun authoritativePassphrase(keyFile: File, key: SecretKey, databaseExists: Boolean): String {
        if (keyFile.exists()) {
            val clear = try { MemoryCrypto.open(key, keyFile.readBytes()) }
                catch (_: Exception) { throw SecureJson.Damaged("facts passphrase cannot be opened") }
            try {
                val passphrase = String(clear, Charsets.UTF_8)
                if (!passphrase.matches(Regex("[0-9a-f]{64}"))) throw SecureJson.Damaged("invalid facts passphrase")
                return passphrase
            } finally { clear.fill(0) }
        }
        if (databaseExists) throw SecureJson.Damaged("facts passphrase is missing; existing database preserved")
        val bytes = ByteArray(KEY_BYTES).also { SecureRandom().nextBytes(it) }
        val fresh = try { bytes.joinToString("") { "%02x".format(it) } } finally { bytes.fill(0) }
        val clear = fresh.toByteArray(Charsets.UTF_8)
        val sealed = try { MemoryCrypto.seal(key, clear) } finally { clear.fill(0) }
        val parent = checkNotNull(keyFile.parentFile)
        val temporary = File.createTempFile("facts-key-", ".sealed", parent)
        try {
            FileOutputStream(temporary).use { stream -> stream.write(sealed); stream.fd.sync() }
            // No replacement option: a key created by another caller must never be overwritten.
            Files.move(temporary.toPath(), keyFile.toPath())
        } finally { temporary.delete() }
        return fresh
    }

    /** The rebuildable archive passphrase: read from its sealed file, or made fresh when missing or unreadable. */
    @Synchronized fun passphrase(keyFile: File, key: SecretKey): String {
        if (keyFile.exists()) {
            val opened = runCatching { String(MemoryCrypto.open(key, keyFile.readBytes()), Charsets.UTF_8) }
                .getOrNull()
            if (opened != null) return opened
            keyFile.renameTo(File(keyFile.path + ".unreadable-" + StorageRecovery.freeTime(keyFile, ".unreadable-")))
        }
        val bytes = ByteArray(KEY_BYTES).also { SecureRandom().nextBytes(it) }
        val fresh = bytes.joinToString("") { "%02x".format(it) }
        atomicReplace(keyFile, MemoryCrypto.seal(key, fresh.toByteArray(Charsets.UTF_8)))
        return fresh
    }
}
