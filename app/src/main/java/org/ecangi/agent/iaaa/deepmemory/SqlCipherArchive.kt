package org.ecangi.agent.iaaa.deepmemory

import android.content.Context
import java.io.File
import java.security.SecureRandom
import javax.crypto.SecretKey
import net.zetetic.database.sqlcipher.SQLiteDatabase
import net.zetetic.database.sqlcipher.SQLiteException

/**
 * The archive index on the phone: SQLite with SQLCipher (whole file encrypted) and an FTS5 full-text table, the
 * combination used by the large encrypted-messaging apps. The passphrase is random, generated once, and kept only
 * sealed under the phone's Keystore key. The file is derived data: if it cannot be opened it is set aside and rebuilt
 * from the conversations, so nothing is ever lost with it.
 */
class SqlCipherArchive private constructor(private val db: SQLiteDatabase) : ArchiveIndex {
    private val none = emptyArray<String>()

    @Synchronized override fun marks(): Map<String, Long> = HashMap<String, Long>().also { out ->
        db.rawQuery("SELECT session, upto FROM marks", none).use {
            while (it.moveToNext()) out[it.getString(0)] = it.getLong(1)
        }
    }

    @Synchronized override fun add(rows: List<ArchiveIndex.Row>, marks: Map<String, Long>) {
        db.beginTransaction()
        try {
            rows.forEach(::insert)
            for ((session, upTo) in marks) {
                db.execSQL("INSERT OR REPLACE INTO marks(session, upto) VALUES (?, ?)", arrayOf<Any?>(session, upTo))
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    private fun insert(row: ArchiveIndex.Row) {
        db.execSQL("INSERT OR IGNORE INTO items(ref, text) VALUES (?, ?)", arrayOf(row.ref, row.text))
        val id = db.rawQuery("SELECT changes(), last_insert_rowid()", none).use { c ->
            if (c.moveToFirst() && c.getLong(0) > 0) c.getLong(1) else null
        } ?: return
        db.execSQL("INSERT INTO fts(rowid, tokens) VALUES (?, ?)",
            arrayOf<Any?>(id, ArchiveQuery.words(row.text).joinToString(" ")))
    }

    @Synchronized override fun search(match: String, limit: Int): List<ArchiveIndex.Row> =
        ArrayList<ArchiveIndex.Row>().also { out ->
            db.rawQuery("SELECT items.ref, items.text FROM fts JOIN items ON items.id = fts.rowid " +
                "WHERE fts MATCH ? ORDER BY bm25(fts) LIMIT ?", arrayOf(match, limit.toString())).use {
                while (it.moveToNext()) out += ArchiveIndex.Row(it.getString(0), it.getString(1))
            }
        }

    @Synchronized override fun count(): Long =
        db.rawQuery("SELECT COUNT(*) FROM items", none).use { if (it.moveToFirst()) it.getLong(0) else 0L }

    @Synchronized override fun docFrequency(words: List<String>): Map<String, Long> =
        HashMap<String, Long>().also { out ->
            if (words.isEmpty()) return@also
            val marks = words.joinToString(",") { "?" }
            db.rawQuery("SELECT term, doc FROM vocab WHERE term IN ($marks)", words.toTypedArray()).use {
                while (it.moveToNext()) out[it.getString(0)] = it.getLong(1)
            }
        }

    companion object {
        private const val KEY_BYTES = 32
        @Volatile private var loaded = false

        /** The archive for this phone, or null when it cannot be opened now (the caller then uses the full scan). */
        fun open(context: Context): SqlCipherArchive? {
            val key = DeviceKey.get() ?: return null
            return try {
                if (!loaded) { System.loadLibrary("sqlcipher"); loaded = true }
                val dir = context.noBackupFilesDir
                val passphrase = passphrase(File(dir, "archive.key"), key)
                val file = File(dir, "eagle_archive.db")
                SqlCipherArchive(try { create(file, passphrase) } catch (_: SQLiteException) {
                    setAside(file)   // wrong key or damaged: derived data, rebuilt from the conversations
                    create(file, passphrase)
                })
            } catch (_: SQLiteException) {
                null
            } catch (_: UnsatisfiedLinkError) {
                null
            } catch (_: java.io.IOException) {
                null
            }
        }

        private fun create(file: File, passphrase: String): SQLiteDatabase {
            val db = SQLiteDatabase.openOrCreateDatabase(file, passphrase, null, null)
            var ready = false
            try {
                db.execSQL("CREATE TABLE IF NOT EXISTS items(id INTEGER PRIMARY KEY, ref TEXT NOT NULL UNIQUE, " +
                    "text TEXT NOT NULL)")
                db.execSQL("CREATE VIRTUAL TABLE IF NOT EXISTS fts USING fts5(tokens)")
                db.execSQL("CREATE VIRTUAL TABLE IF NOT EXISTS vocab USING fts5vocab(fts, 'row')")
                db.execSQL("CREATE TABLE IF NOT EXISTS marks(session TEXT PRIMARY KEY NOT NULL, upto INTEGER NOT NULL)")
                ready = true
            } finally {
                if (!ready) db.close()
            }
            return db
        }

        private fun setAside(file: File) {
            val now = System.currentTimeMillis()
            listOf("", "-journal", "-wal", "-shm").map { File(file.path + it) }.filter { it.exists() }
                .forEach { it.renameTo(File(it.path + ".unreadable-$now")) }
        }

        private fun passphrase(keyFile: File, key: SecretKey): String {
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
}

/** One archive per process; null off the phone or when it cannot be opened. */
object ArchiveHolder {
    @Volatile private var archive: SqlCipherArchive? = null

    @Synchronized fun get(context: Context): ArchiveIndex? {
        archive?.let { return it }
        return SqlCipherArchive.open(context.applicationContext)?.also { archive = it }
    }
}
