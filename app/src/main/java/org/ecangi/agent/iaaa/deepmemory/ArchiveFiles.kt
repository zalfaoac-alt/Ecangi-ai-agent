package org.ecangi.agent.iaaa.deepmemory

import java.io.File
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
        val now = System.currentTimeMillis()
        listOf("", "-journal", "-wal", "-shm").map { File(file.path + it) }.filter { it.exists() }
            .forEach { it.renameTo(File(it.path + ".unreadable-$now")) }
    }

    /** The database passphrase: read from its sealed file, or made fresh (and sealed) when missing or unreadable. */
    fun passphrase(keyFile: File, key: SecretKey): String {
        if (keyFile.exists()) {
            val opened = runCatching { String(MemoryCrypto.open(key, keyFile.readBytes()), Charsets.UTF_8) }
                .getOrNull()
            if (opened != null) return opened
            keyFile.renameTo(File(keyFile.path + ".unreadable-" + System.currentTimeMillis()))
        }
        val bytes = ByteArray(KEY_BYTES).also { SecureRandom().nextBytes(it) }
        val fresh = bytes.joinToString("") { "%02x".format(it) }
        keyFile.writeBytes(MemoryCrypto.seal(key, fresh.toByteArray(Charsets.UTF_8)))
        return fresh
    }
}
