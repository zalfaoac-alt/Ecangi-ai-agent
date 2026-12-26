package org.ecangi.agent.iaaa.deepmemory

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.CancellationException
import org.ecangi.agent.iaaa.perf.PhoneRoom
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
    } catch (e: Exception) {
        refuse(ledger, if (PhoneRoom.isFull(e)) BackupProblem.PHONE_FULL else BackupProblem.MEMORY_UNREADABLE)
    }

    /** For a snapshot with nothing left behind it. */
    private val COMPLETE: (() -> Unit) -> Boolean = { report -> report(); true }

    /**
     * true = every place he chose outside Eagle holds this snapshot, read back and compared. Success is recorded only
     * inside [complete]; when that refuses, something he authorized is in no storage and nothing is called saved.
     */
    fun write(ledger: BackupLedger, ring: RecoveryKeyring.State, json: String, everywhere: Boolean,
              complete: (() -> Unit) -> Boolean = COMPLETE): Boolean {
        val sealed = sealed(ledger, ring, json) ?: return false
        val now = System.currentTimeMillis()
        val chosen = automatic.filter { ledger.status(it).chosen }.associateWith(ledger::choice)
        var full = false   // said to him by its name: a copy "failed" alone does not tell him to free some space
        val results = chosen.filterKeys { everywhere || !recentCloud(it, ledger, now) }.mapValues { (t, choice) ->
            runCatching { copy(ledger, t, choice, ring, sealed) }.onFailure { full = full || PhoneRoom.isFull(it) }.getOrDefault(false)
        }
        val reported = complete {
            ledger.problem = BackupProblem.PHONE_FULL.takeIf { full }
            results.forEach { (t, ok) -> ledger.record(t, ok, now, chosen[t]) }
        }
        val outside = automatic.filter { it != BackupTarget.PHONE && ledger.status(it).chosen }
        return if (!reported) refuse(ledger, BackupProblem.NOT_COMPLETE) else outside.isNotEmpty() && outside.all {
            holds(chosen[it], ledger.choice(it), results[it], ledger.status(it))
        }
    }

    /**
     * Pure: a place he chose after the run began ([before] is not [now]) holds nothing yet. One that this run left out
     * ([written] = null) holds its last good copy.
     */
    fun holds(before: String?, now: String?, written: Boolean?, s: TargetStatus): Boolean =
        before != null && before == now && (written ?: (s.okAt > 0 && s.failingSince == 0L))

    private fun sealed(ledger: BackupLedger, ring: RecoveryKeyring.State, json: String): ByteArray? {
        if (!MemoryBackupSlots.fits(json.toByteArray(Charsets.UTF_8).size)) {
            refuse(ledger, BackupProblem.TOO_LARGE)
            return null
        }
        return MemoryBackupSlots.sealed(ring.key, ring.header, json)
    }

    private fun recentCloud(t: BackupTarget, ledger: BackupLedger, now: Long): Boolean =
        t == BackupTarget.CLOUD && recent(ledger.status(t), now)

    /** Pure: a cloud copy that went well within the last hour. One dated in the future is made again. */
    fun recent(s: TargetStatus, now: Long): Boolean =
        s.failingSince == 0L && !RecoveryReadiness.passed(s.okAt, now, CLOUD_EVERY_MS)

    private fun copy(ledger: BackupLedger, t: BackupTarget, choice: String?, ring: RecoveryKeyring.State,
                     sealed: ByteArray): Boolean {
        val place = checkNotNull(ledger.place(t, choice, ring.header.id, ring.held)) { "backup place not available" }
        val today = LocalDate.now()
        val saved = MemoryBackupSlots.save(ring.key, ring.header, sealed, place, ring.earlier)
        val dated = BackupHistory.name(ring.header.id, today)
        if (!saved || ledger.day(t) == dated) return saved
        val keys = ring.earlier + (MemoryBackupSlots.namespace(ring.header.id) to ring.key)
        return BackupHistory.keep(ring.header.id, sealed, place, today) {
            MemoryBackupSlots.standing(dated, it, keys)?.trust == MemoryBackupSlots.PROVEN
        }.also { if (it) ledger.day(t, dated, choice) }
    }

    /** The file he keeps apart. Written once, read back, compared; opened by any of his credentials. */
    fun offline(context: Context, ring: RecoveryKeyring.State, json: String, target: Uri,
                complete: (() -> Unit) -> Boolean = COMPLETE): Boolean {
        val ledger = BackupLedger(context)
        val sealed = sealed(ledger, ring, json) ?: return false
        val resolver = context.contentResolver
        checkNotNull(resolver.openOutputStream(target, "wt")) { "cannot write the file" }.use { it.write(sealed) }
        val back = checkNotNull(resolver.openInputStream(target)) { "cannot read the file" }
            .use(MemoryBackupSlots::boundedRead)
        val exact = back.contentEquals(sealed)
        val reported = complete {
            ledger.choose(BackupTarget.OFFLINE, listOf(target))
            ledger.record(BackupTarget.OFFLINE, exact, System.currentTimeMillis())
        }
        return if (reported) exact else refuse(ledger, BackupProblem.NOT_COMPLETE)
    }
}
