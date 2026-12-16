package org.ecangi.agent.iaaa.deepmemory

import android.content.Context
import java.io.File
import javax.crypto.SecretKey
import net.zetetic.database.sqlcipher.SQLiteDatabase

/** The fact rows over any [SqlPort]: one row per fact, and one "migrated" mark. */
class SqlFactTable(private val sql: SqlPort) : FactTable {
    override fun migrated(): Boolean =
        sql.query("SELECT v FROM meta WHERE k = 'migrated'", emptyArray()).isNotEmpty()

    override fun forEachBody(each: (String) -> Unit) =
        sql.stream("SELECT body FROM facts", emptyArray()) { each(it[0] as String) }

    override fun write(upserts: Map<String, String>, removed: Collection<String>, markMigrated: Boolean) {
        sql.transaction {
            for ((id, body) in upserts) {
                sql.exec("INSERT OR REPLACE INTO facts(id, body) VALUES (?, ?)", arrayOf(id, body))
            }
            for (id in removed) sql.exec("DELETE FROM facts WHERE id = ?", arrayOf(id))
            if (markMigrated) sql.exec("INSERT OR REPLACE INTO meta(k, v) VALUES ('migrated', '1')", emptyArray())
        }
    }

    companion object {
        val SCHEMA = listOf(
            "CREATE TABLE IF NOT EXISTS facts(id TEXT PRIMARY KEY NOT NULL, body TEXT NOT NULL)",
            "CREATE TABLE IF NOT EXISTS meta(k TEXT PRIMARY KEY NOT NULL, v TEXT NOT NULL)",
        )
    }
}

/** Sets the "rows are the truth" flag before the import is committed, so an interrupted start never falls back. */
class FlaggedFactTable(private val inner: FactTable, private val flag: File) : FactTable by inner {
    override fun write(upserts: Map<String, String>, removed: Collection<String>, markMigrated: Boolean) {
        if (markMigrated) flag.writeText("1")
        inner.write(upserts, removed, markMigrated)
    }
}

/**
 * The facts database on the phone (SQLCipher, own random passphrase sealed under the device key). Unlike the archive
 * index it is the owner's data: it is never set aside or rebuilt, only opened or reported unavailable.
 */
object FactDatabase {
    private const val FLAG = "facts-rows.created"
    @Volatile private var loaded = false

    /** Null = still on the old single file. After the move, an unopenable database gives an unavailable backend. */
    fun backend(context: Context, legacy: () -> List<FactStore.Fact>): FactBackend? {
        val dir = context.applicationContext.noBackupFilesDir
        val flag = File(dir, FLAG)
        val table = DeviceKey.get()?.let { key -> runCatching { open(dir, key) }.getOrNull() }
        return when {
            table != null -> RowFactBackend(FlaggedFactTable(table, flag), legacy)
            flag.exists() -> UnavailableFactBackend("the facts database cannot be opened now; nothing was changed")
            else -> null
        }
    }

    private fun open(dir: File, key: SecretKey): FactTable {
        if (!loaded) { System.loadLibrary("sqlcipher"); loaded = true }
        val passphrase = ArchiveFiles.passphrase(File(dir, "facts-key.enc"), key)
        val db = SQLiteDatabase.openOrCreateDatabase(File(dir, "eagle_facts.db"), passphrase, null, null)
        var ready = false
        try {
            SqlFactTable.SCHEMA.forEach(db::execSQL)
            ready = true
        } finally {
            if (!ready) db.close()
        }
        return SqlFactTable(CipherPort(db))
    }
}
