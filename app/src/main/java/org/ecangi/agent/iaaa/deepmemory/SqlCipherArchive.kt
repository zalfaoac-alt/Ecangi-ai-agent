package org.ecangi.agent.iaaa.deepmemory

import android.content.Context
import android.database.Cursor
import java.io.File
import javax.crypto.SecretKey
import net.zetetic.database.sqlcipher.SQLiteDatabase

/** What the archive needs from a database; the phone's SQLCipher implements it, tests use a plain fake. */
interface SqlPort {
    fun exec(sql: String, args: Array<Any?>)
    fun query(sql: String, args: Array<String>): List<List<Any?>>
    fun <T> transaction(block: () -> T): T
    /** Rows one at a time, for results too large to hold as a list. */
    fun stream(sql: String, args: Array<String>, each: (List<Any?>) -> Unit) = query(sql, args).forEach(each)
}

internal fun SqlPort.integrity(): List<String> =
    query("PRAGMA quick_check(8)", emptyArray()).map { it.firstOrNull().toString() }

/** The archive's statements, over any [SqlPort]. */
class SqlArchive(private val sql: SqlPort) : ArchiveIndex {
    /** SQLite's own check of the whole file: "ok", or what is wrong. */
    fun integrity(): List<String> = sql.integrity()

    private val none = emptyArray<String>()

    @Synchronized override fun marks(): Map<String, Long> =
        sql.query("SELECT session, upto FROM marks", none).associate { it[0] as String to it[1] as Long }

    @Synchronized override fun add(rows: List<ArchiveIndex.Row>, marks: Map<String, Long>) {
        sql.transaction {
            rows.forEach(::insert)
            for ((session, upTo) in marks) {
                sql.exec("INSERT OR REPLACE INTO marks(session, upto) VALUES (?, ?)", arrayOf(session, upTo))
            }
        }
    }

    private fun insert(row: ArchiveIndex.Row) {
        sql.exec("INSERT OR IGNORE INTO items(ref, text) VALUES (?, ?)", arrayOf(row.ref, row.text))
        val made = sql.query("SELECT changes(), last_insert_rowid()", none).firstOrNull() ?: return
        if ((made[0] as Long) <= 0) return
        sql.exec("INSERT INTO fts(rowid, tokens) VALUES (?, ?)",
            arrayOf(made[1], ArchiveQuery.words(row.text).joinToString(" ")))
    }

    @Synchronized override fun search(match: String, limit: Int): List<ArchiveIndex.Row> =
        sql.query("SELECT items.ref, items.text FROM fts JOIN items ON items.id = fts.rowid " +
            "WHERE fts MATCH ? ORDER BY bm25(fts) LIMIT ?", arrayOf(match, limit.toString()))
            .map { ArchiveIndex.Row(it[0] as String, it[1] as String) }

    @Synchronized override fun remove(session: String) {
        // Every reference is "chat:<session>:<time>"; ';' is the character after ':', so this is exactly its range.
        val range = arrayOf<Any?>("chat:$session:", "chat:$session;")
        sql.transaction {
            sql.exec("DELETE FROM fts WHERE rowid IN (SELECT id FROM items WHERE ref >= ? AND ref < ?)", range)
            sql.exec("DELETE FROM items WHERE ref >= ? AND ref < ?", range)
            sql.exec("DELETE FROM marks WHERE session = ?", arrayOf(session))
        }
    }

    @Synchronized override fun count(): Long =
        sql.query("SELECT COUNT(*) FROM items", none).firstOrNull()?.get(0) as? Long ?: 0L

    @Synchronized override fun docFrequency(words: List<String>): Map<String, Long> =
        if (words.isEmpty()) emptyMap()
        else sql.query(ArchiveFiles.vocabQuery(words.size), words.toTypedArray())
            .associate { it[0] as String to it[1] as Long }
}

/** The phone's database, as a [SqlPort]. */
internal class CipherPort(private val db: SQLiteDatabase) : SqlPort {
    /** A database error is reported as an unreadable store, never as a crash. */
    private fun <T> guarded(step: () -> T): T =
        runCatching(step).getOrElse { throw SecureJson.Damaged("database error", it) }

    override fun exec(sql: String, args: Array<Any?>) = guarded { db.execSQL(sql, args) }

    override fun query(sql: String, args: Array<String>): List<List<Any?>> =
        ArrayList<List<Any?>>().also { out -> stream(sql, args) { out += it } }

    override fun stream(sql: String, args: Array<String>, each: (List<Any?>) -> Unit) = guarded {
        db.rawQuery(sql, args).use { c ->
            while (c.moveToNext()) {
                each(List(c.columnCount) { i ->
                    if (c.getType(i) == Cursor.FIELD_TYPE_INTEGER) c.getLong(i) else c.getString(i)
                })
            }
        }
    }

    override fun <T> transaction(block: () -> T): T = guarded {
        db.beginTransaction()
        try {
            block().also { db.setTransactionSuccessful() }
        } finally {
            db.endTransaction()
        }
    }
}

/**
 * The archive index on the phone: SQLite with SQLCipher (whole file encrypted) and an FTS5 full-text table, the
 * combination used by the large encrypted-messaging apps. The passphrase is random, generated once, and kept only
 * sealed under the phone's Keystore key. The file is derived data: if it cannot be opened it is set aside and rebuilt
 * from the conversations, so nothing is ever lost with it.
 */
object SqlCipherArchive {
    @Volatile private var loaded = false

    /** The archive for this phone, or null when it cannot be opened now (the caller then uses the full scan). */
    fun open(context: Context): SqlArchive? {
        val key = DeviceKey.get() ?: return null
        return runCatching { opened(context, key) }.getOrNull()
    }

    /** False: there is no archive on this phone, so nothing of a chat can be left in it. */
    fun exists(context: Context): Boolean = file(context).exists()

    private fun file(context: Context) = File(context.noBackupFilesDir, "eagle_archive.db")

    private fun opened(context: Context, key: SecretKey): SqlArchive {
        if (!loaded) { System.loadLibrary("sqlcipher"); loaded = true }
        val dir = context.noBackupFilesDir
        val passphrase = ArchiveFiles.passphrase(File(dir, "archive-key.enc"), key)
        val file = file(context)
        // Wrong key or damaged file: derived data, set aside and rebuilt from the conversations.
        return SqlArchive(CipherPort(runCatching { create(file, passphrase) }.getOrElse {
            ArchiveFiles.setAside(file)
            create(file, passphrase)
        }))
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

/** One archive per process; null off the phone or when it cannot be opened. */
object ArchiveHolder {
    @Volatile private var archive: SqlArchive? = null

    @Synchronized fun get(context: Context): ArchiveIndex? {
        archive?.let { return it }
        return SqlCipherArchive.open(context.applicationContext)?.also { archive = it }
    }
}
