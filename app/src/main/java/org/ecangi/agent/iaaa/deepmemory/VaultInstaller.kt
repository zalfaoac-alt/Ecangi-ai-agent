package org.ecangi.agent.iaaa.deepmemory

import java.io.File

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
        // A recovery from a lost key that the app did not live to finish goes on first, before any store is opened.
        if (!LostKeyRecovery.resume(context)) {
            SecureJson.unavailableRoot = context.applicationContext.filesDir
            health = Health.UNAVAILABLE
            return
        }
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
     * Final C1 check: a database that is not this phone's recorded memory never becomes it with its contents. Before
     * the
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
        val now = maxOf(requested, System.currentTimeMillis(), VaultRouting.lastLoss(r, SecureJson.vault))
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
