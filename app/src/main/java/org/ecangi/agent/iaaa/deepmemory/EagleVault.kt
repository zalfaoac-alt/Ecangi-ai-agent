package org.ecangi.agent.iaaa.deepmemory

import java.io.File

/**
 * Memory unification (plan step 3): one store for every memory record on the phone. Each record is one named
 * document, sealed with the phone's key before it reaches the vault, so the vault itself never holds plain text.
 * A write keeps the previous sealed version beside the new one (replaces the ".prev" file), and an unreadable record
 * is moved to a side table, never deleted. The Android implementation is one SQLite database ([SqliteVault]).
 */
interface EagleVault {
    class Row(val body: ByteArray, val prev: ByteArray?)
    class Aside(val id: Long, val name: String, val at: Long, val reason: String)

    /** The app directory whose memory files are served by this vault. */
    val root: File

    fun load(name: String): Row?
    /** One atomic step: the current body becomes the previous version. */
    fun store(name: String, body: ByteArray)
    /** Several records in one transaction: all are written or none (used by migration). */
    fun storeAll(rows: Map<String, ByteArray>)
    /** Moves the record to the side table (kept for review) and removes it from use. */
    /**
     * C1-AUD-06: in ONE transaction, keeps the damaged current body aside (never deleted) and stores [body] with
     * [lastGood] as its previous version, so the last good version is never replaced by the damaged one.
     */
    /** C2 (11): what was set aside, for the owner to review (newest first). */
    fun asideRows(): List<EagleVault.Aside>
    fun asideBody(id: Long): ByteArray?
    /** The owner's explicit choice only: removes one kept row for good. */
    fun dropAside(id: Long)

    fun replaceDamaged(name: String, body: ByteArray, lastGood: ByteArray)

    fun setAside(name: String, reason: String)
    /** When the record was last set aside (epoch ms), or null. */
    fun lastAsideAt(name: String): Long?
    fun names(): Set<String>
    /** Deletes a record outright. Only for an explicit reset (tests, owner's full erase); stores never call it. */
    fun remove(name: String)
}

/** Which memory files the vault serves. Task, schedule, stop and replay-fence state stay in their own files (EAG-020). */
object VaultRouting {
    const val DATABASE = "eagle_vault.db"

    /** A row holding the database's own identity; never a memory record (not in [ROUTED]). */
    const val IDENTITY = "__eagle_vault_identity"

    val ROUTED: Set<String> = setOf(
        "deepmemory/facts.json", "deepmemory/summaries.json", "chat_sessions.json", "sovereign_memory.json",
        "sovereign_memory_trash.json", "projects.json", "usage.json", "source_ledger.json", "improvement_log.json",
        "improvement_decisions.json"
    )

    /** The vault name of [file], or null when the file is not a routed memory file under [root]. */
    fun nameOf(root: File, file: File): String? {
        val base = root.canonicalFile
        val target = file.canonicalFile
        if (!target.path.startsWith(base.path + File.separator)) return null
        val relative = target.path.substring(base.path.length + 1).replace(File.separatorChar, '/')
        return relative.takeIf { it in ROUTED }
    }

    /** Files that belong to a legacy store (the primary and its write companions). */
    fun companions(file: File): List<File> =
        listOf("", ".prev", ".tmp", ".prev.tmp", ".bak", ".new").map { File(file.path + it) }
}

/** The vault on the phone: one SQLite database in the app's private storage, holding only sealed records. */
class SqliteVault private constructor(override val root: File, private val db: android.database.sqlite.SQLiteDatabase) : EagleVault {
    companion object {
        fun open(context: android.content.Context): SqliteVault = open(context, VaultRouting.DATABASE, context.applicationContext.filesDir)

        /** A separate database serving a separate directory (tests). */
        fun open(context: android.content.Context, database: String, root: File): SqliteVault {
            val app = context.applicationContext
            val path = app.getDatabasePath(database)
            // A file that is not an SQLite database at all is moved aside before the library touches it.
            if (path.isFile && path.length() > 0 && !isSqlite(path)) setAside(path)
            return runCatching { SqliteVault(root, helper(app, database).writableDatabase) }.getOrElse { first ->
                // Corruption found while opening: the handler has moved the file aside; open once more on a fresh file.
                if (path.exists()) throw first
                SqliteVault(root, helper(app, database).writableDatabase)
            }
        }

        private val HEADER = "SQLite format 3\u0000".toByteArray(Charsets.US_ASCII)
        private const val REPLACED_DAMAGED = "damaged body kept; replaced over the last good version"

        /** Set when a damaged database was moved aside and a fresh one created; read once by the installer. */
        @Volatile private var replacedDamaged = false
        fun consumeReplacedDamaged(): Boolean = replacedDamaged.also { replacedDamaged = false }

        private fun isSqlite(path: File): Boolean = runCatching {
            java.io.FileInputStream(path).use { input -> val head = ByteArray(HEADER.size); input.read(head) == HEADER.size && head.contentEquals(HEADER) }
        }.getOrDefault(false)

        /** Never deleted: the database and its journal files are renamed beside themselves and the owner is told. */
        private fun setAside(path: File) {
            val now = System.currentTimeMillis()
            listOf("", "-journal", "-wal", "-shm").map { File(path.path + it) }.filter { it.exists() }
                .forEach { check(it.renameTo(File(it.path + ".corrupt-$now"))) { "cannot set aside ${it.name}" } }
            replacedDamaged = true
            SecureJson.setAside = VaultRouting.DATABASE
        }

        private fun helper(app: android.content.Context, database: String): android.database.sqlite.SQLiteOpenHelper {
            // Android's default handler DELETES a corrupt database; this one closes it and moves it aside instead.
            val keepCorrupt = android.database.DatabaseErrorHandler { db ->
                if (db.isOpen) runCatching { db.close() }
                setAside(File(db.path))
            }
            return object : android.database.sqlite.SQLiteOpenHelper(app, database, null, 1, keepCorrupt) {
                override fun onCreate(db: android.database.sqlite.SQLiteDatabase) {
                    db.execSQL("CREATE TABLE docs (name TEXT PRIMARY KEY NOT NULL, body BLOB NOT NULL, prev BLOB, updated INTEGER NOT NULL)")
                    db.execSQL("CREATE TABLE aside (id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL, body BLOB, prev BLOB, " +
                        "at INTEGER NOT NULL, reason TEXT NOT NULL)")
                }
                override fun onUpgrade(db: android.database.sqlite.SQLiteDatabase, old: Int, new: Int) = Unit
            }
        }
    }

    override fun load(name: String): EagleVault.Row? =
        db.rawQuery("SELECT body, prev FROM docs WHERE name = ?", arrayOf(name)).use { c ->
            if (c.moveToFirst()) EagleVault.Row(c.getBlob(0), if (c.isNull(1)) null else c.getBlob(1)) else null
        }

    override fun store(name: String, body: ByteArray) = storeAll(mapOf(name to body))

    override fun storeAll(rows: Map<String, ByteArray>) = inTransaction {
        val now = System.currentTimeMillis()
        rows.forEach { (name, body) ->
            val values = android.content.ContentValues().apply {
                put("name", name); put("body", body); put("updated", now)
                load(name)?.body?.let { put("prev", it) } ?: putNull("prev")
            }
            check(db.insertWithOnConflict("docs", null, values, android.database.sqlite.SQLiteDatabase.CONFLICT_REPLACE) != -1L) {
                "vault write failed for $name"
            }
        }
    }

    override fun setAside(name: String, reason: String) = inTransaction {
        val row = load(name) ?: return@inTransaction
        val values = android.content.ContentValues().apply {
            put("name", name); put("body", row.body); row.prev?.let { put("prev", it) } ?: putNull("prev")
            put("at", System.currentTimeMillis()); put("reason", reason)
        }
        check(db.insert("aside", null, values) != -1L) { "vault could not set $name aside" }
        db.delete("docs", "name = ?", arrayOf(name))
    }

    override fun replaceDamaged(name: String, body: ByteArray, lastGood: ByteArray) = inTransaction {
        val now = System.currentTimeMillis()
        load(name)?.let { row ->
            val kept = android.content.ContentValues().apply {
                put("name", name); put("body", row.body); row.prev?.let { put("prev", it) } ?: putNull("prev")
                put("at", now); put("reason", REPLACED_DAMAGED)
            }
            check(db.insert("aside", null, kept) != -1L) { "vault could not keep the damaged $name" }
        }
        val values = android.content.ContentValues().apply { put("name", name); put("body", body); put("prev", lastGood); put("updated", now) }
        check(db.insertWithOnConflict("docs", null, values, android.database.sqlite.SQLiteDatabase.CONFLICT_REPLACE) != -1L) {
            "vault write failed for $name"
        }
    }

    override fun asideRows(): List<EagleVault.Aside> =
        db.rawQuery("SELECT id, name, at, reason FROM aside ORDER BY at DESC, id DESC", null).use { c ->
            buildList { while (c.moveToNext()) add(EagleVault.Aside(c.getLong(0), c.getString(1), c.getLong(2), c.getString(3))) }
        }

    override fun asideBody(id: Long): ByteArray? =
        db.rawQuery("SELECT body FROM aside WHERE id = ?", arrayOf(id.toString())).use { c -> if (c.moveToFirst() && !c.isNull(0)) c.getBlob(0) else null }

    override fun dropAside(id: Long) = inTransaction { db.delete("aside", "id = ?", arrayOf(id.toString())) }

    /** Only records set aside for the owner count (a damaged body kept while recovering does not block the record). */
    override fun lastAsideAt(name: String): Long? =
        db.rawQuery("SELECT MAX(at) FROM aside WHERE name = ? AND reason != '$REPLACED_DAMAGED'", arrayOf(name)).use { c ->
            if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null
        }

    override fun names(): Set<String> =
        db.rawQuery("SELECT name FROM docs", null).use { c -> buildSet { while (c.moveToNext()) add(c.getString(0)) } }

    override fun remove(name: String) = inTransaction { db.delete("docs", "name = ?", arrayOf(name)) }

    private fun inTransaction(block: () -> Unit) {
        db.beginTransaction()
        try { block(); db.setTransactionSuccessful() } finally { db.endTransaction() }
    }
}

/**
 * The vault's standing as the memory authority, kept in a small plain file beside it (no memory content, no secrets).
 * [migrated]: the vault became the single authority; old files are never used again. [damaged]: a damaged database
 * was set aside after that and the owner has not yet chosen to restore or start afresh. [acknowledgedAt]: records set
 * aside up to this time were accepted by the owner as a fresh start.
 */
internal data class VaultState(val migrated: Boolean = false, val damaged: Boolean = false, val acknowledgedAt: Long = 0,
                               /** The identity written inside the authoritative database (C1-AUD-02). */
                               val vaultId: String? = null) {
    companion object {
        const val FILE = "eagle_vault_state.json"

        fun read(root: File): VaultState {
            val f = File(root, FILE)
            if (!f.isFile) return VaultState()
            // An unreadable state file never lowers protection: treat the vault as the authority.
            return runCatching {
                val o = org.json.JSONObject(f.readText())
                VaultState(o.getBoolean("migrated"), o.optBoolean("damaged"), o.optLong("acknowledgedAt"),
                    o.optString("vaultId").takeIf { it.isNotEmpty() })
            }.getOrElse { VaultState(migrated = true) }
        }

        fun write(root: File, state: VaultState) {
            val f = File(root, FILE); val tmp = File(root, "$FILE.tmp")
            java.io.FileOutputStream(tmp).use {
                it.write(org.json.JSONObject().put("migrated", state.migrated).put("damaged", state.damaged)
                    .put("acknowledgedAt", state.acknowledgedAt).put("vaultId", state.vaultId ?: "").toString().toByteArray()); it.fd.sync()
            }
            java.nio.file.Files.move(tmp.toPath(), f.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                java.nio.file.StandardCopyOption.ATOMIC_MOVE)
        }

        /** Old files renamed by a past migration prove the vault already became the authority (state file lost). */
        fun migrationEvidence(root: File): Boolean = VaultRouting.ROUTED.any { name ->
            val f = File(root, name)
            f.parentFile?.list()?.any { it.startsWith(f.name + ".") && ".migrated-" in it } == true
        }
    }
}

/** Opens the vault and migrates the memory files once per process, before any screen, worker or receiver runs. */
object VaultInstaller {
    /** FILES_ONLY: never migrated, files are still the authority. OK: the vault is. DAMAGED: the vault was replaced
     *  after damage and waits for the owner. UNAVAILABLE: migrated before but cannot open now; nothing is used instead. */
    enum class Health { FILES_ONLY, OK, DAMAGED, UNAVAILABLE }

    class Opened(val vault: EagleVault, val replacedDamaged: Boolean)

    @Volatile var health: Health = Health.FILES_ONLY
        private set
    @Volatile var lastMigrated: Set<String> = emptySet()
        private set
    @Volatile private var root: File? = null

    @Synchronized fun install(context: android.content.Context) {
        if (SecureJson.vault != null || SecureJson.unavailableRoot != null) return
        DeviceKey.init(context)
        MemoryBackup.holdIfPending(context)
        installWith(context.applicationContext.filesDir) {
            val vault = SqliteVault.open(context)
            Opened(vault, SqliteVault.consumeReplacedDamaged())
        }
    }

    /** The decision itself, separate from Android so it can be tested with any vault. */
    @Synchronized internal fun installWith(root: File, open: () -> Opened): Health {
        this.root = root
        var state = VaultState.read(root)
        val authority = state.migrated || VaultState.migrationEvidence(root)
        SecureJson.acknowledgedAt = state.acknowledgedAt
        val opened = runCatching(open).getOrElse {
            runCatching { android.util.Log.e("EagleVault", "vault cannot open", it) }
            // Before any migration the files are still the only authority; after it they are never used again.
            SecureJson.vault = null
            if (authority) { SecureJson.unavailableRoot = root; health = Health.UNAVAILABLE } else health = Health.FILES_ONLY
            return health
        }
        val vault = opened.vault
        SecureJson.vault = vault
        SecureJson.unavailableRoot = null
        val mark = runCatching { vault.load(VaultRouting.IDENTITY)?.body?.let { String(it, Charsets.UTF_8) } }.getOrNull()
        // C1-AUD-02: once the vault is the authority, a database that is not the one recorded (deleted and recreated
        // empty, zero-length, replaced half-way, another file) is a loss, never a new empty memory.
        val notTheAuthority = authority && when {
            state.vaultId != null -> mark != state.vaultId
            else -> mark == null && VaultRouting.ROUTED.none { runCatching { vault.load(it) }.getOrNull() != null }
        }
        SecureJson.vaultForeign = (opened.replacedDamaged || notTheAuthority) && authority
        if ((opened.replacedDamaged || notTheAuthority) && authority && !state.damaged) { state = state.copy(damaged = true); VaultState.write(root, state) }
        SecureJson.vaultDamaged = state.damaged
        val keyReady = !DeviceKey.lost && DeviceKey.get() != null
        // C1-AUD-01: old files are imported only while the first migration is unfinished; the identity is written
        // only when it completes, so it (or the state) proves completion even if the state file is lost.
        val completed = state.migrated || mark != null
        val outcome = runCatching { VaultMigration.migrate(vault, importAllowed = !completed) }
            .onFailure { runCatching { android.util.Log.e("EagleVault", "migration deferred", it) } }.getOrNull()
        lastMigrated = outcome?.imported ?: emptySet()
        SecureJson.unresolved = outcome?.unresolved ?: emptySet()
        // C1-AUD-05: complete only when every old record found was moved (none unreadable, none deferred).
        if (outcome?.complete == true && keyReady && !state.migrated) { state = state.copy(migrated = true); VaultState.write(root, state) }
        if (state.migrated && !state.damaged) state = recordIdentity(root, vault, state, mark)
        SecureJson.vaultAuthority = state.migrated
        if (keyReady) runCatching { VaultMigration.sealRetired(root) }
        health = if (state.damaged) Health.DAMAGED else Health.OK
        return health
    }

    private fun recordIdentity(root: File, vault: EagleVault, state: VaultState, mark: String?): VaultState {
        if (mark != null && mark == state.vaultId) return state
        val id = mark ?: java.util.UUID.randomUUID().toString().also { vault.store(VaultRouting.IDENTITY, it.toByteArray(Charsets.UTF_8)) }
        return state.copy(vaultId = id).also { VaultState.write(root, it) }
    }

    /**
     * Final C1 check: a database that is not this phone's recorded memory never becomes it with its contents. Before the
     * owner's fresh start or restore, every record it holds is set aside (kept, never deleted) and it receives a new
     * identity at once, so a later start does not set aside again what a partial restore wrote. The damaged state stays
     * until the owner's decision completes.
     */
    @Synchronized fun setAsideForeignRecords() {
        if (!SecureJson.vaultForeign) return
        val r = root ?: return
        val v = SecureJson.vault ?: return
        VaultRouting.ROUTED.filter { v.load(it) != null }.forEach { v.setAside(it, "foreign database: not this phone's memory") }
        val id = java.util.UUID.randomUUID().toString()
        v.store(VaultRouting.IDENTITY, id.toByteArray(Charsets.UTF_8))
        VaultState.write(r, VaultState.read(r).copy(vaultId = id))
        SecureJson.vaultForeign = false
    }

    /**
     * The owner restores a backup over lost records. While it runs, lost records count as empty destinations; the
     * damaged state is cleared only after the whole restore succeeded. A failed or partial restore leaves it reported.
     */
    inline fun <T> underOwnerRestore(decides: Boolean = true, block: () -> T): T {
        setAsideForeignRecords()   // a restore fills this phone's memory; it never merges a foreign database's records
        val previous = SecureJson.restoreWriter.get()
        SecureJson.restoreWriter.set(true)
        SecureJson.restoring = true
        val result = try { block() } finally { SecureJson.restoring = false; SecureJson.restoreWriter.set(previous) }
        // A restore of a whole backup is the owner's decision about what was lost; importing one kept record is not.
        if (decides) acceptFreshStart()
        return result
    }

    /** The owner chose to restore or to start afresh: records set aside until now stop blocking reads. */
    @Synchronized fun acceptFreshStart(requested: Long = System.currentTimeMillis()) {
        val r = root ?: return
        setAsideForeignRecords()   // "start afresh" starts empty; it never adopts a foreign database's records
        val now = maxOf(requested, System.currentTimeMillis())
        var state = VaultState.read(r).copy(damaged = false, acknowledgedAt = now)
        // C1-AUD-05: an old record the migration could not read is given up by the owner: kept, sealed, never deleted
        // (".unreadable-…"); the migration then completes at the next start.
        SecureJson.unresolved.forEach { SecureJson.retireLegacy(File(r, it), ".unreadable-$now") }
        SecureJson.unresolved = emptySet()
        // This database becomes the recorded authority from now on (C1-AUD-02), once the migration completed.
        if (state.migrated) SecureJson.vault?.let { v ->
            val id = java.util.UUID.randomUUID().toString()
            v.store(VaultRouting.IDENTITY, id.toByteArray(Charsets.UTF_8)); state = state.copy(vaultId = id)
        }
        VaultState.write(r, state)
        SecureJson.vaultDamaged = false; SecureJson.acknowledgedAt = now
        if (health == Health.DAMAGED) health = Health.OK
    }
}
