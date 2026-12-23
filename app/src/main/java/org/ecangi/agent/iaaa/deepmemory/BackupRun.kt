package org.ecangi.agent.iaaa.deepmemory

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.CancellationException
import java.time.LocalDate

/** Writes one snapshot to every place the owner chose. A place that fails never stops or harms the others. */
internal object BackupRun {
    /** After each answer the cloud copy is refreshed at most hourly; "save now" and the timed run always do it. */
    private const val CLOUD_EVERY_MS = 3_600_000L
    private val automatic = BackupTarget.entries - BackupTarget.OFFLINE

    /** Records why nothing was written; the last good copies stay as they are. */
    fun refuse(ledger: BackupLedger, why: BackupProblem): Boolean {
        ledger.problem = why
        return false
    }

    /** Whatever stops a backup before any place is reached is recorded, never swallowed (AL-MEM-03). */
    suspend fun reported(ledger: BackupLedger, block: suspend () -> Boolean): Boolean = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        refuse(ledger, BackupProblem.MEMORY_UNREADABLE)
    }

    /** true = every place he chose outside Eagle holds this snapshot, read back and compared. */
    fun write(ledger: BackupLedger, ring: RecoveryKeyring.State, json: String, everywhere: Boolean): Boolean {
        val sealed = sealed(ledger, ring, json) ?: return false
        ledger.problem = null
        val now = System.currentTimeMillis()
        val results = automatic.filter { ledger.status(it).chosen && (everywhere || !recentCloud(it, ledger, now)) }
            .associateWith { t ->
                val choice = ledger.choice(t)
                val done = runCatching { copy(ledger, t, ring, sealed) }.getOrDefault(false)
                ledger.record(t, done, now, choice)
                done
            }
        val outside = automatic.filter { it != BackupTarget.PHONE && ledger.status(it).chosen }
        return outside.isNotEmpty() && outside.all { results[it] ?: (ledger.status(it).failingSince == 0L) }
    }

    private fun sealed(ledger: BackupLedger, ring: RecoveryKeyring.State, json: String): ByteArray? {
        if (!MemoryBackupSlots.fits(json.toByteArray(Charsets.UTF_8).size)) {
            refuse(ledger, BackupProblem.TOO_LARGE)
            return null
        }
        return MemoryBackupSlots.sealed(ring.key, ring.header, json)
    }

    private fun recentCloud(t: BackupTarget, ledger: BackupLedger, now: Long): Boolean =
        t == BackupTarget.CLOUD && ledger.status(t).run { failingSince == 0L && now - okAt < CLOUD_EVERY_MS }

    private fun copy(ledger: BackupLedger, t: BackupTarget, ring: RecoveryKeyring.State, sealed: ByteArray): Boolean {
        val place = checkNotNull(ledger.place(t, ring.header.id)) { "backup place not available" }
        val today = LocalDate.now()
        val saved = MemoryBackupSlots.save(ring.key, ring.header, sealed, place, ring.earlier)
        val dated = BackupHistory.name(ring.header.id, today)
        if (!saved || ledger.day(t) == dated) return saved
        return BackupHistory.keep(ring.header.id, sealed, place, today).also { if (it) ledger.day(t, dated) }
    }

    /** The file he keeps apart. Written once, read back, compared; opened by any of his credentials. */
    fun offline(context: Context, ring: RecoveryKeyring.State, json: String, target: Uri): Boolean {
        val ledger = BackupLedger(context)
        val sealed = sealed(ledger, ring, json) ?: return false
        val resolver = context.contentResolver
        checkNotNull(resolver.openOutputStream(target, "wt")) { "cannot write the file" }.use { it.write(sealed) }
        val back = checkNotNull(resolver.openInputStream(target)) { "cannot read the file" }
            .use(MemoryBackupSlots::boundedRead)
        val exact = back.contentEquals(sealed)
        ledger.choose(BackupTarget.OFFLINE, listOf(target))
        ledger.record(BackupTarget.OFFLINE, exact, System.currentTimeMillis())
        return exact
    }
}
