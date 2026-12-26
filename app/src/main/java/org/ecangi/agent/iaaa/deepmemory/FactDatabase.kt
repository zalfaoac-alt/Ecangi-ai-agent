package org.ecangi.agent.iaaa.deepmemory

import android.content.Context
import org.ecangi.agent.iaaa.StorageRecovery
import java.io.File
import javax.crypto.SecretKey
import net.zetetic.database.sqlcipher.SQLiteDatabase

/** The fact rows over any [SqlPort]: a row per fact (insertion order kept), a full-text table, a "migrated" mark. */
class SqlFactTable(private val sql: SqlPort) : FactTable {
    private val none = emptyArray<String>()

    override fun migrated(): Boolean = sql.query("SELECT v FROM meta WHERE k = 'migrated'", none).isNotEmpty()

    override fun bodies(by: FactIndex, value: String): List<String> =
        sql.query("SELECT body FROM facts WHERE ${by.where} ORDER BY seq", arrayOf(value)).map { it[0] as String }

    override fun forEachBody(each: (String) -> Unit) =
        sql.stream("SELECT body FROM facts ORDER BY seq", none) { each(it[0] as String) }

    override fun search(match: String, limit: Int): List<String> =
        sql.query("SELECT facts.body FROM fts JOIN facts ON facts.seq = fts.rowid " +
            "WHERE fts MATCH ? AND facts.trashed = 0 ORDER BY bm25(fts) LIMIT ?", arrayOf(match, limit.toString())).map { it[0] as String }

    /** Kept in the meta table (counting a million rows takes over a second); counted once when it is not there yet. */
    override fun count(): Long = sql.query("SELECT v FROM meta WHERE k = 'count'", none).firstOrNull()?.let { it[0].toString().toLong() }
        ?: counted()

    private fun counted(): Long = sql.query("SELECT COUNT(*) FROM facts", none).firstOrNull()?.get(0) as? Long ?: 0L

    override fun write(upserts: List<FactRow>, removed: Collection<String>, markMigrated: Boolean) {
        sql.transaction {
            val before = count()
            sql.exec("INSERT OR REPLACE INTO meta(k, v) VALUES ('count', ?)", arrayOf(before.toString()))
            val added = upserts.count(::upsert) - removed.count(::remove)
            if (added != 0) sql.exec("UPDATE meta SET v = CAST(v AS INTEGER) + ? WHERE k = 'count'", arrayOf(added.toLong()))
            if (markMigrated) sql.exec("INSERT OR REPLACE INTO meta(k, v) VALUES ('migrated', '1')", emptyArray())
        }
    }

    /** True when the fact is new. */
    private fun upsert(r: FactRow): Boolean {
        val known = sql.query("SELECT 1 FROM facts WHERE id = ?", arrayOf(r.id)).isNotEmpty()
        sql.exec("INSERT INTO facts(id, norm, slot, contradicts, kind, trashed, body) VALUES (?, ?, ?, ?, ?, ?, ?) " +
            "ON CONFLICT(id) DO UPDATE SET norm = excluded.norm, slot = excluded.slot, " +
            "contradicts = excluded.contradicts, kind = excluded.kind, trashed = excluded.trashed, body = excluded.body",
            arrayOf(r.id, r.norm, r.slot, r.contradicts, r.kind, if (r.trashed) 1L else 0L, r.body))
        val seq = sql.query("SELECT seq FROM facts WHERE id = ?", arrayOf(r.id)).first()[0]
        sql.exec("DELETE FROM fts WHERE rowid = ?", arrayOf(seq))
        sql.exec("INSERT INTO fts(rowid, tokens) VALUES (?, ?)", arrayOf(seq, r.tokens))
        return !known
    }

    /** True when the fact existed. */
    private fun remove(id: String): Boolean {
        val seq = sql.query("SELECT seq FROM facts WHERE id = ?", arrayOf(id)).firstOrNull() ?: return false
        sql.exec("DELETE FROM fts WHERE rowid = ?", arrayOf(seq[0]))
        sql.exec("DELETE FROM facts WHERE id = ?", arrayOf(id))
        return true
    }

    companion object {
        val SCHEMA = listOf(
            "CREATE TABLE IF NOT EXISTS facts(seq INTEGER PRIMARY KEY, id TEXT NOT NULL UNIQUE, norm TEXT NOT NULL, " +
                "slot TEXT NOT NULL, contradicts TEXT NOT NULL, kind TEXT NOT NULL, trashed INTEGER NOT NULL, " +
                "body TEXT NOT NULL)",
            "CREATE INDEX IF NOT EXISTS facts_norm ON facts(norm)",
            "CREATE INDEX IF NOT EXISTS facts_slot ON facts(slot) WHERE slot <> ''",
            "CREATE INDEX IF NOT EXISTS facts_slotted ON facts(seq) WHERE slot <> ''",
            "CREATE INDEX IF NOT EXISTS facts_doubts ON facts(contradicts) WHERE contradicts <> ''",
            "CREATE INDEX IF NOT EXISTS facts_profile ON facts(kind, trashed)",
            "CREATE VIRTUAL TABLE IF NOT EXISTS fts USING fts5(tokens)",
            "CREATE TABLE IF NOT EXISTS meta(k TEXT PRIMARY KEY NOT NULL, v TEXT NOT NULL)",
        )
    }
}

/** Sets the "rows are the truth" flag before the import is committed, so an interrupted start never falls back. */
class FlaggedFactTable(private val inner: FactTable, private val flag: File) : FactTable by inner {
    override fun write(upserts: List<FactRow>, removed: Collection<String>, markMigrated: Boolean) {
        if (markMigrated) StorageRecovery.writeAtomically(flag, "1")
        inner.write(upserts, removed, markMigrated)
    }
}

/**
 * The facts database on the phone (SQLCipher, own random passphrase sealed under the device key). Unlike the archive
 * index it is the owner's data: it is never set aside or rebuilt, only opened or reported unavailable.
 */
object FactDatabase {
    private const val FLAG = "facts-rows.created"
    private const val DATABASE = "eagle_facts.db"
    private const val KEY = "facts-key.enc"

    internal fun databaseEvidence(dir: File): Boolean = File(dir, FLAG).exists() ||
        listOf("", "-journal", "-wal", "-shm").any { File(dir, DATABASE + it).exists() }

    internal fun authorityEvidence(dir: File): Boolean = databaseEvidence(dir) || File(dir, KEY).exists()
    @Volatile private var loaded = false

    /** Null = still on the old single file. After the move, an unopenable database gives an unavailable backend. */
    fun backend(context: Context, legacy: () -> List<FactStore.Fact>): FactBackend? {
        val dir = context.applicationContext.noBackupFilesDir
        val flag = File(dir, FLAG)
        val table = DeviceKey.get()?.let { key -> runCatching { open(dir, key) }.getOrNull() }
        return when {
            table != null -> RowFactBackend(FlaggedFactTable(table, flag), legacy) { DeviceKey.get() != null }
            authorityEvidence(dir) -> UnavailableFactBackend("the facts database cannot be opened now; nothing was changed")
            else -> null
        }
    }

    /** Opens (or creates) the database in [dir] under [key]. */
    internal fun open(dir: File, key: SecretKey): FactTable = SqlFactTable(openPort(dir, key))

    /** Reads the whole facts database through on a connection of its own. */
    internal fun integrity(dir: File, key: SecretKey): List<String> = database(dir, key).let { db ->
        try { CipherPort(db).integrity() } finally { db.close() }
    }

    internal fun openPort(dir: File, key: SecretKey): SqlPort = CipherPort(database(dir, key))

    @Synchronized private fun database(dir: File, key: SecretKey): SQLiteDatabase {
        if (!loaded) { System.loadLibrary("sqlcipher"); loaded = true }
        val database = File(dir, DATABASE)
        val existing = databaseEvidence(dir)
        if (existing && (!database.isFile || database.length() == 0L))
            throw SecureJson.Damaged("authoritative facts database is missing or empty; nothing recreated")
        val passphrase = ArchiveFiles.authoritativePassphrase(File(dir, KEY), key, existing)
        val db = SQLiteDatabase.openOrCreateDatabase(database, passphrase, null, null)
        var ready = false
        try {
            SqlFactTable.SCHEMA.forEach(db::execSQL)
            ready = true
        } finally {
            if (!ready) db.close()
        }
        return db
    }
}
