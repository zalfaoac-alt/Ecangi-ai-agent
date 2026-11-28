package org.ecangi.agent.iaaa.archive

import net.zetetic.database.sqlcipher.SQLiteDatabase
import org.ecangi.agent.iaaa.deepmemory.SecretFilter
import java.io.File

/**
 * The encrypted archive: SQLCipher (page-level encryption, WAL and journal included) with an FTS5 index inside
 * the same database. Writes are transactional; duplicates (same source and same content) are refused;
 * corrections are new records; deletion is logical first and purge removes the text (secure_delete).
 * Opening never reads or re-indexes the whole archive.
 */
class ArchiveStore private constructor(private val db: SQLiteDatabase) : AutoCloseable {

    companion object {
        /** Pure write policy: why a record must not be stored, or null when it may be stored. */
        fun refusal(r: ArchiveRecord): String? =
            if (SecretFilter.isSecret(r.body)) "secret-looking content is never archived" else null

        fun open(file: File, key: ByteArray): ArchiveStore {
            System.loadLibrary("sqlcipher")
            file.parentFile?.mkdirs()
            val db = SQLiteDatabase.openOrCreateDatabase(file, key, null, null, null)
            try {
                migrate(db)
            } catch (e: Exception) {
                db.close()
                throw e
            }
            return ArchiveStore(db)
        }

        private fun migrate(db: SQLiteDatabase) {
            // PRAGMAs that return a row must go through rawQuery (execSQL refuses them on this SQLCipher build).
            db.rawQuery("PRAGMA secure_delete = ON", null).use { it.moveToFirst() }
            db.rawQuery("PRAGMA temp_store = MEMORY", null).use { it.moveToFirst() }
            // WAL: readers and the writer do not block each other; the -wal file is part of what must stay encrypted.
            db.rawQuery("PRAGMA journal_mode = WAL", null).use { it.moveToFirst() }
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS records (" +
                    "rowid INTEGER PRIMARY KEY, id TEXT NOT NULL UNIQUE, source_ref TEXT NOT NULL, kind TEXT NOT NULL, " +
                    "recorded_at INTEGER NOT NULL, valid_at INTEGER NOT NULL, sha256 TEXT NOT NULL, body TEXT NOT NULL, " +
                    "supersedes TEXT NOT NULL DEFAULT '', deleted_at INTEGER NOT NULL DEFAULT 0)"
            )
            db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS records_dup ON records(source_ref, sha256)")
            db.execSQL("CREATE VIRTUAL TABLE IF NOT EXISTS records_fts USING fts5(body)")
        }
    }

    /** Stores [records] in one transaction. Returns how many were new (duplicates are skipped, not errors). */
    fun insertAll(records: List<ArchiveRecord>): Int {
        var added = 0
        db.beginTransaction()
        try {
            for (r in records) {
                refusal(r)?.let { throw IllegalArgumentException(it) }
                db.execSQL(
                    "INSERT OR IGNORE INTO records(id, source_ref, kind, recorded_at, valid_at, sha256, body, supersedes) " +
                        "VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                    arrayOf(r.id, r.sourceRef, r.kind, r.recordedAt, r.validAt, r.sha256, r.body, r.supersedes)
                )
                val inserted = db.rawQuery("SELECT changes(), last_insert_rowid()", null).use { c ->
                    c.moveToFirst(); c.getLong(0) to c.getLong(1)
                }
                if (inserted.first == 1L) {
                    db.execSQL("INSERT INTO records_fts(rowid, body) VALUES (?, ?)", arrayOf(inserted.second, r.body))
                    added++
                }
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        return added
    }

    fun get(id: String): ArchiveRecord? = db.rawQuery(
        "SELECT id, source_ref, kind, recorded_at, valid_at, body, supersedes FROM records WHERE id = ? AND deleted_at = 0",
        arrayOf(id)
    ).use { c -> if (c.moveToFirst()) row(c) else null }

    /** Ranked full-text search over live records. The query is built by [FtsQuery]; empty words give no result. */
    fun search(words: String, limit: Int): List<ArchiveRecord> {
        val match = FtsQuery.build(words)
        if (match.isEmpty()) return emptyList()
        return db.rawQuery(
            "SELECT r.id, r.source_ref, r.kind, r.recorded_at, r.valid_at, r.body, r.supersedes " +
                "FROM records_fts JOIN records r ON r.rowid = records_fts.rowid " +
                "WHERE records_fts MATCH ? AND r.deleted_at = 0 ORDER BY bm25(records_fts) LIMIT ?",
            arrayOf(match, limit.toString())
        ).use { c -> buildList { while (c.moveToNext()) add(row(c)) } }
    }

    fun count(): Long = db.rawQuery("SELECT COUNT(*) FROM records WHERE deleted_at = 0", null).use { c -> c.moveToFirst(); c.getLong(0) }

    /** Recomputes the content hash of a stored record; false when it differs or the record is missing. */
    fun verify(id: String): Boolean = db.rawQuery("SELECT body, sha256 FROM records WHERE id = ?", arrayOf(id)).use { c ->
        c.moveToFirst() && ArchiveRecord.sha256Hex(c.getString(0)) == c.getString(1)
    }

    /** Hides the record from search and get; the text stays until [purge]. */
    fun logicalDelete(id: String): Boolean {
        db.execSQL("UPDATE records SET deleted_at = ? WHERE id = ? AND deleted_at = 0", arrayOf(System.currentTimeMillis(), id))
        return changed()
    }

    /** Removes the record and its index entry; with secure_delete the old bytes are overwritten on the spot. */
    fun purge(id: String): Boolean {
        db.beginTransaction()
        try {
            db.execSQL("DELETE FROM records_fts WHERE rowid = (SELECT rowid FROM records WHERE id = ?)", arrayOf(id))
            db.execSQL("DELETE FROM records WHERE id = ?", arrayOf(id))
            val gone = changed()
            db.setTransactionSuccessful()
            return gone
        } finally {
            db.endTransaction()
        }
    }

    private fun changed(): Boolean = db.rawQuery("SELECT changes()", null).use { c -> c.moveToFirst(); c.getLong(0) > 0 }

    private fun row(c: android.database.Cursor) = ArchiveRecord(
        id = c.getString(0), sourceRef = c.getString(1), kind = c.getString(2),
        recordedAt = c.getLong(3), validAt = c.getLong(4), body = c.getString(5), supersedes = c.getString(6),
    )

    override fun close() = db.close()
}
