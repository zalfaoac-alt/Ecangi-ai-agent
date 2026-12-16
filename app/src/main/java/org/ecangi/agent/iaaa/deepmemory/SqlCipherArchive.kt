package org.ecangi.agent.iaaa.deepmemory

import android.content.Context
import java.io.File
import javax.crypto.SecretKey
import net.zetetic.database.sqlcipher.SQLiteDatabase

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
            db.rawQuery(ArchiveFiles.vocabQuery(words.size), words.toTypedArray()).use {
                while (it.moveToNext()) out[it.getString(0)] = it.getLong(1)
            }
        }

    companion object {
        @Volatile private var loaded = false

        /** The archive for this phone, or null when it cannot be opened now (the caller then uses the full scan). */
        fun open(context: Context): SqlCipherArchive? {
            val key = DeviceKey.get() ?: return null
            return runCatching { opened(context, key) }.getOrNull()
        }

        private fun opened(context: Context, key: SecretKey): SqlCipherArchive {
            if (!loaded) { System.loadLibrary("sqlcipher"); loaded = true }
            val dir = context.noBackupFilesDir
            val passphrase = ArchiveFiles.passphrase(File(dir, "archive-key.enc"), key)
            val file = File(dir, "eagle_archive.db")
            // Wrong key or damaged file: derived data, set aside and rebuilt from the conversations.
            return SqlCipherArchive(runCatching { create(file, passphrase) }.getOrElse {
                ArchiveFiles.setAside(file)
                create(file, passphrase)
            })
        }

        private fun create(file: File, passphrase: String): SQLiteDatabase {
            val db = SQLiteDatabase.openOrCreateDatabase(file, passphrase, null, null)
            var ready = false
            try {
                ArchiveFiles.SCHEMA.forEach(db::execSQL)
                ready = true
            } finally {
                if (!ready) db.close()
            }
            return db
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
