package org.ecangi.agent.iaaa.deepmemory

import java.io.File
import org.ecangi.agent.iaaa.StorageRecovery

/**
 * How memory files are read and written: sealed with the phone's key, replaced in one atomic step, with the
 * previous good version kept beside it (".prev", also sealed). An older plain file is read once and sealed on the
 * next write (migration). A file that cannot be opened while the key is missing is never replaced; broken bytes
 * (key fine) are set aside, never deleted, and the owner is told.
 */
object SecureJson {
    open class Damaged(message: String, cause: Throwable? = null) : Exception(message, cause)

    /** Pure-ish: the text inside [bytes] (sealed or legacy plain). */
    fun decode(bytes: ByteArray): String {
        if (!MemoryCrypto.isSealed(bytes)) return String(bytes, Charsets.UTF_8)
        val key = DeviceKey.get() ?: throw Damaged("memory is encrypted but this phone's key is unavailable")
        return try { String(MemoryCrypto.open(key, bytes), Charsets.UTF_8) } catch (e: Exception) { throw e as? KeyRefused ?: Damaged("cannot open memory file", e) }
    }

    /**
     * Sealed with the phone's key. On the phone it fails closed: when the key cannot be had right now (Keystore busy,
     * not created, lost) nothing is written — never plain text. Only off a phone (unit tests) is plain JSON written.
     */
    fun encode(text: String): ByteArray = text.toByteArray(Charsets.UTF_8).let { plain ->
        val key = DeviceKey.get()
        when {
            key != null -> MemoryCrypto.seal(key, plain)
            DeviceKey.onPhone -> throw Damaged("the phone's memory key is unavailable right now: not saved (never written in plain text)")
            else -> plain
        }
    }

    /** The text of a store (null = no file yet). Same safety as [read]: a missing key throws, broken bytes are set aside. */
    fun text(file: File): String? { var out: String? = null; read(file) { out = it }; return out }

    /** null = no file yet. Falls back to the previous good version; throws [Damaged] when neither opens. */
    fun read(file: File, parse: (String) -> Unit) {
        refuseIfUnavailable(file)
        route(file)?.let { name ->
            val v = checkNotNull(vault)
            refuseIfUntrusted(name)
            v.load(name)?.let { row -> readRow(name, row, parse); return }
            refuseIfLost(name, v)   // an absent record is "empty" only when nothing of it was lost
            if (vaultAuthority) return   // after migration no old file is ever read (it is imported at the next start)
        }
        val prev = File(file.path + ".prev")
        if (!file.exists() && !prev.exists()) return
        val first = runCatching { parse(decode(file.readBytes())) }
        if (first.opened()) return
        val second = if (prev.exists()) runCatching { parse(decode(prev.readBytes())) } else Result.failure(first.exceptionOrNull()!!)
        if (second.opened()) { recovered = file.path; return }
        // Key missing right now: keep everything untouched and try again later.
        if (DeviceKey.lost || DeviceKey.get() == null) throw Damaged("memory file ${file.name} cannot be read", first.exceptionOrNull())
        // Key fine, bytes broken in both copies: keep them aside (never deleted) and start this store afresh,
        // so memory keeps working. The owner is told (setAside); a store that a copy must carry stops copies until he
        // restores or starts afresh ([VaultRouting.lostFiles]).
        val at = VaultRouting.lostAt(file, lossTime())
        listOf(file, prev).filter { it.exists() }.forEach { moveAside(it, ".damaged-$at" + VaultRouting.LOST) }
        setAside = file.name
    }

    /** A new loss is always later than his last decision, also when the phone's clock was set back since. */
    fun lossTime(): Long = maxOf(System.currentTimeMillis(), acknowledgedAt + 1)

    /** A store whose broken copies were set aside and started afresh (shown to the owner). */
    @Volatile var setAside: String? = null

    /** Renames [f] beside itself; throws (never overwrites) when the name is taken or the rename fails. */
    fun moveAside(f: File, suffix: String): Unit = File(f.path + suffix).let { to ->
        if (to.exists() || !f.renameTo(to)) throw Damaged("cannot set aside ${f.name}")
    }

    /** The last file that had to fall back to its previous version (shown to the owner). */
    @Volatile var recovered: String? = null

    fun write(file: File, text: String) { writeWhen(file, text, CommitGate.ALWAYS) }

    /** [write], but [gate] decides at the last step; false = it refused and the record is as it was. */
    internal fun writeWhen(file: File, text: String, gate: CommitGate): Boolean {
        refuseIfUnavailable(file)
        route(file)?.let { name -> return storeRow(name, file, gate) { encode(text) } }
        file.parentFile?.mkdirs()
        // Serialize preparation with the final replacement. Both sealed generations are prepared before the gate;
        // a refusal must not rotate the previous generation or move a damaged primary aside.
        return synchronized(StorageRecovery.lockOf(File(file.path + ".tmp"))) {
            writeFileWhen(file, text, gate)
        }
    }

    private fun writeFileWhen(file: File, text: String, gate: CommitGate): Boolean {
        if (DeviceKey.lost) throw Damaged("the phone's memory key is gone: restore from the passphrase backup")
        val next = encode(text)
        if (!file.exists()) return atomicReplace(file, next, gate)
        val old = file.readBytes()
        // Decryption alone is insufficient: malformed JSON must never become the last good previous copy.
        val readable = runCatching { VaultMigration.wellFormed(decode(old)) }.run { opened() && getOrThrow() }
        if (!readable) {
            if (DeviceKey.get() == null) throw Damaged("refusing to overwrite unreadable ${file.name}")
            return atomicReplace(file, next, CommitGate { replace ->
                gate.commit {
                    moveAside(file, ".damaged-" + System.currentTimeMillis())
                    setAside = file.name
                    replace()
                }
            })
        }
        val previous = File(file.path + ".prev")
        // Do not silently continue if preserving the previous good generation is impossible.
        if (previous.exists() && !previous.isFile) throw Damaged("cannot preserve previous memory generation")
        val sealed = if (MemoryCrypto.isSealed(old)) old else encode(String(old, Charsets.UTF_8))
        // Nested staging: each temporary file is flushed before the single outer decision, so refusing it leaves
        // both current and previous files untouched. A failed rotation throws rather than claiming success.
        return atomicReplace(previous, sealed, CommitGate { rotate ->
            atomicReplace(file, next, CommitGate { replace ->
                gate.commit { rotate(); replace() }
            })
        })
    }

    // ---- Memory unification: routed files live in the vault (EagleVault); everything else stays a file. ----

    /** Set once on the phone (VaultInstaller); tests may set an in-memory vault. */
    @Volatile var vault: EagleVault? = null

    /** The vault was the authority but cannot open now: its memory files are refused, never served from old files. */
    @Volatile var unavailableRoot: File? = null
    /** The database was replaced after damage and the owner has not chosen yet: absent records are not "empty". */
    @Volatile var vaultDamaged: Boolean = false
    /** Records set aside up to this time were accepted by the owner as a fresh start. */
    @Volatile var acknowledgedAt: Long = 0
    /** Old records the migration could not read (C1-AUD-05): reported and never written over until the owner decides. */
    @Volatile var unresolved: Set<String> = emptySet()

    /**
     * C1-AUD-04/05: ordinary access stops BEFORE any row is returned when the database is not the recorded authority
     * (or was replaced after damage), and for an old record the migration could not read. Only the owner's restore passes.
     */
    private fun refuseIfUntrusted(name: String) {
        if (restoreCaller()) return
        if (vaultDamaged) throw Damaged("this memory database is not the recorded one or was replaced after damage; restore or start afresh")
        if (name in unresolved) throw Damaged("old memory record $name could not be read into the vault; it is kept as it is")
    }

    /** The open database is not this phone's recorded memory (another identity, or replaced after damage). */
    @Volatile var vaultForeign: Boolean = false

    /** True only inside [VaultInstaller.underOwnerRestore]: the owner's restore may fill lost records. */
    @Volatile var restoring: Boolean = false

    /**
     * C2 (concurrency): only the restore itself may use the restore window. It runs with this set on its own thread or
     * coroutine (see [VaultInstaller.underOwnerRestore] and MemoryBackup's coroutine element); any other writer during
     * the window is refused, so nothing is written alongside a restore and nothing bypasses the C1 rules.
     */
    val restoreWriter: ThreadLocal<Boolean> = ThreadLocal()

    /**
     * C2-AUD-01: a restore is pending (interrupted, or not yet verified and committed). Until the owner completes it,
     * nothing else is written over that unverified state; reading for display goes on.
     */
    @Volatile var restoreHeld: Boolean = false
    fun restoreCaller(): Boolean = restoring && restoreWriter.get() == true

    /** Whether the owner has decided about [file]'s set-aside record (accepted a fresh start, or is restoring now). */
    fun decided(file: File): Boolean = restoreCaller() || (lastAsideAt(file) ?: 0) <= acknowledgedAt

    /** The vault is the only authority (migration done): an old file that reappears is never read as memory. */
    @Volatile var vaultAuthority: Boolean = false

    private fun refuseIfUnavailable(file: File) {
        val r = unavailableRoot ?: return
        if (VaultRouting.nameOf(r, file) != null) throw Damaged("the memory database is unavailable now; old files are not used instead")
    }

    /**
     * C1 (the one rule every consumer goes through): a routed record that was lost - the database replaced after damage,
     * or the record set aside - and that the owner has not yet decided about is neither "absent" nor "empty".
     */
    private fun lost(name: String, v: EagleVault): Boolean =
        !restoreCaller() && v.load(name) == null && (vaultDamaged || (v.lastAsideAt(name) ?: 0) > acknowledgedAt)

    private fun refuseIfLost(name: String, v: EagleVault) {
        if (!lost(name, v)) return
        throw Damaged(if (vaultDamaged) "the memory database was damaged and set aside; restore from a backup or start afresh"
            else "memory record $name was set aside; restore or start afresh")
    }

    /** Whether a caller may read the old file of [file]: only before migration, and never while the vault is unavailable. */
    fun legacyReadable(file: File): Boolean {
        if (unavailableRoot?.let { VaultRouting.nameOf(it, file) } != null) return false
        return !(vaultAuthority && route(file) != null)
    }

    /** Records lost and not yet accepted by the owner (shown on the memory screen). */
    fun recordsAwaitingOwner(): List<String> {
        val v = vault ?: return emptyList()
        val records = VaultRouting.ROUTED.filter {
            (v.load(it) == null && (v.lastAsideAt(it) ?: 0) > acknowledgedAt) || it in unresolved
        }
        return records + VaultRouting.lostFiles(v.root, acknowledgedAt)
    }

    private fun route(file: File): String? = vault?.let { VaultRouting.nameOf(it.root, file) }

    /** Also true while the vault is unavailable, so a caller routes its write here (and is refused) instead of to a file. */
    fun isRouted(file: File): Boolean = route(file) != null || unavailableRoot?.let { VaultRouting.nameOf(it, file) } != null

    /** The stored sealed bytes of a routed file; null = not routed, or nothing stored and nothing lost.
     *  Throws [Damaged] when the vault is unavailable or the record was lost (never a silent null). */
    fun storedBytes(file: File): ByteArray? {
        refuseIfUnavailable(file)
        val name = route(file) ?: return null
        val v = checkNotNull(vault)
        refuseIfUntrusted(name)
        v.load(name)?.let { return it.body }
        refuseIfLost(name, v)
        return null   // callers that then look at old files only do so before migration (see vaultAuthority)
    }

    /** True when the store has anything: a vault record, or a legacy file or companion not yet migrated. */
    fun exists(file: File): Boolean {
        // Lost or unreachable memory "exists": the caller then reads it and gets the error, never an empty store.
        unavailableRoot?.let { r -> if (VaultRouting.nameOf(r, file) != null) return true }
        route(file)?.let { name ->
            val v = checkNotNull(vault)
            if (!restoreCaller() && (vaultDamaged || name in unresolved)) return true
            if (v.load(name) != null || lost(name, v)) return true
            if (vaultAuthority) return false
        }
        return VaultRouting.companions(file).any { it.exists() }
    }

    /** A routed record that cannot be used is moved to the side table (never deleted). */
    fun setAsideStored(file: File): Boolean {
        val name = route(file) ?: return false
        if (vault?.load(name) == null) return false
        vault?.setAside(name, "unreadable"); setAside = name
        return true
    }

    /** When the routed record was last set aside, or null. */
    fun lastAsideAt(file: File): Long? = route(file)?.let { vault?.lastAsideAt(it) }

    /** Stores already-sealed bytes for a routed file. false = not routed (caller writes its own file). */
    fun storeSealed(file: File, sealed: ByteArray): Boolean {
        val name = route(file) ?: return false
        storeRow(name, file, CommitGate.ALWAYS) { sealed }
        return true
    }

    /** A vault row is always sealed when a key exists: unsealed bytes there are damage, never plain (or blank) memory. */
    private fun openRow(body: ByteArray): String {
        if (!MemoryCrypto.isSealed(body) && DeviceKey.get() != null) throw Damaged("memory record is not sealed: damaged")
        return decode(body)
    }

    private fun readRow(name: String, row: EagleVault.Row, parse: (String) -> Unit) {
        val first = runCatching { parse(openRow(row.body)) }
        if (first.opened()) return
        val second = row.prev?.let { p -> runCatching { parse(openRow(p)) } } ?: Result.failure(first.exceptionOrNull()!!)
        if (second.opened()) { recovered = name; return }
        if (DeviceKey.lost || DeviceKey.get() == null) throw Damaged("memory record $name cannot be read", first.exceptionOrNull())
        vault?.setAside(name, "damaged"); setAside = name
        // Kept aside, never deleted; this read reports the loss instead of answering as if the store were empty.
        throw Damaged("memory record $name was damaged and set aside; restore or start afresh", first.exceptionOrNull())
    }

    /** Same rules as a file write: never over something unreadable right now, never plain text on the phone. */
    private fun storeRow(name: String, file: File, gate: CommitGate, sealed: () -> ByteArray): Boolean {
        val v = checkNotNull(vault)
        if (DeviceKey.lost) throw Damaged("the phone's memory key is gone: restore from the passphrase backup")
        if (restoring && !restoreCaller()) throw Damaged("a restore is in progress; nothing was written alongside it")
        if (restoreHeld && !restoreCaller()) throw Damaged("a restore is unfinished; select the same backup file to complete it. Nothing was written")
        refuseIfUntrusted(name)
        refuseIfLost(name, v)   // writing now would silently replace what was lost; the owner decides first
        var lastGood: ByteArray? = null
        v.load(name)?.let { row ->
            // C1-AUD-03: a write never replaces a record that cannot be opened (sealed or not). Readable through its
            // previous version it was recovered, and the write goes on; otherwise it is kept aside and the write refused.
            // "Readable" means it opens AND is a whole JSON record (every memory record is one); garbage that happens to
            // decrypt is damage too.
            val readable = { b: ByteArray -> runCatching { VaultMigration.wellFormed(openRow(b)) }.run { opened() && getOrThrow() } }
            if (!readable(row.body) && row.prev?.let(readable) != true) {
                if (DeviceKey.lost || DeviceKey.get() == null) throw Damaged("refusing to overwrite unreadable $name")
                v.setAside(name, "damaged"); setAside = name
                throw Damaged("memory record $name was damaged and set aside; nothing was written; restore or start afresh")
            }
            if (!readable(row.body)) lastGood = row.prev   // recovered: the good previous version must survive this write
        }
        val done = v.storeWhen(name, sealed(), lastGood, gate)
        if (done) stored(name, file, wasDamaged = lastGood != null)
        return done
    }

    private fun stored(name: String, file: File, wasDamaged: Boolean) {
        if (wasDamaged) recovered = name
        retireLegacy(file)
    }

    /** After the vault holds the record, the old files are renamed beside themselves (".migrated-…"), never deleted. */
    internal fun retireLegacy(file: File, suffix: String = ".migrated-" + System.currentTimeMillis()) {
        VaultRouting.companions(file).filter { it.exists() }.forEach { f ->
            val kept = File(f.path + suffix)
            if (!kept.exists() && f.renameTo(kept)) runCatching { sealInPlace(kept) }
        }
    }

    /** A kept old copy is sealed if it was plain text, so no readable memory stays beside the vault (art. 5.3). */
    internal fun sealInPlace(f: File) {
        if (!f.isFile) return
        val bytes = f.readBytes()
        if (bytes.isEmpty() || MemoryCrypto.isSealed(bytes)) return
        if (DeviceKey.lost || DeviceKey.get() == null) return
        atomicReplace(f, encode(String(bytes, Charsets.UTF_8)))
    }
}
