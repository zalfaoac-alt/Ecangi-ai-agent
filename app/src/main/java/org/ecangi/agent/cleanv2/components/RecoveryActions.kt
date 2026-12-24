package org.ecangi.agent.cleanv2.components

import android.content.Context
import android.net.Uri
import org.ecangi.agent.iaaa.deepmemory.BackupLedger
import org.ecangi.agent.iaaa.deepmemory.BackupProblem
import org.ecangi.agent.iaaa.deepmemory.BackupTarget
import org.ecangi.agent.iaaa.deepmemory.Credential
import org.ecangi.agent.iaaa.deepmemory.DeviceKey
import org.ecangi.agent.iaaa.deepmemory.LostKeyRecovery
import org.ecangi.agent.iaaa.deepmemory.MemoryBackup
import org.ecangi.agent.iaaa.deepmemory.MemoryBackupSlots
import org.ecangi.agent.iaaa.deepmemory.Missing
import org.ecangi.agent.iaaa.deepmemory.RecoveryCode
import org.ecangi.agent.iaaa.deepmemory.RecoveryKeyring
import org.ecangi.agent.iaaa.deepmemory.RecoveryReadiness
import org.ecangi.agent.iaaa.deepmemory.TargetStatus

/** What the recovery screen shows, read again after every action. */
internal class RecoveryView(val credentials: Map<Credential, Long?>, val targets: Map<BackupTarget, TargetStatus>,
                            val problem: BackupProblem?, val missing: Set<Missing>, val keyLost: Boolean,
                            /** They open only copies from before a replacement, until he types them once. */
                            val waiting: Set<Credential> = emptySet())

/** The work behind the recovery screen; everything here runs off the main thread. */
internal object RecoveryActions {
    fun view(context: Context, now: Long = System.currentTimeMillis()): RecoveryView {
        val rings = RecoveryKeyring.of(context)
        val ring = runCatching { rings.state() }.getOrNull()
        val known = when {
            LostKeyRecovery.unfinished(context) -> BackupProblem.RESTORE_PENDING
            ring == null && rings.enrolled() -> BackupProblem.MEMORY_UNREADABLE
            else -> null
        }
        return view(BackupLedger(context), ring, DeviceKey.lost, now, known)
    }

    fun view(ledger: BackupLedger, ring: RecoveryKeyring.State?, lost: Boolean, now: Long,
             known: BackupProblem? = null): RecoveryView {
        val enrolled = ring?.credentials.orEmpty()
        val waiting = ring?.waiting.orEmpty().map { it.slot.credential }.toSet()
        val targets = BackupTarget.entries.associateWith(ledger::status)
        val problem = known ?: if (ring == null) BackupProblem.NO_CREDENTIAL else ledger.problem
        return RecoveryView(enrolled.associateWith { ring?.verifiedAt?.get(it) }, targets, problem,
            RecoveryReadiness.missing(enrolled, ring?.verified.orEmpty(), targets, problem, now) +
                waiting.map { Missing.CREDENTIAL_CHECK }, lost, waiting)
    }

    /** Creates or replaces one code and puts it into fresh copies at once. It is returned once, kept nowhere. */
    suspend fun newCode(context: Context, credential: Credential): String {
        val code = RecoveryCode.create()
        check(MemoryBackup.setCredential(context, credential, code.toCharArray())) { "the code could not be saved" }
        MemoryBackup.autoBackup(context, everywhere = true)
        return code
    }

    suspend fun choose(context: Context, target: BackupTarget, uris: List<Uri>): Boolean {
        BackupLedger(context).grant(target, uris)
        MemoryBackup.autoBackup(context, everywhere = true)
        return BackupLedger(context).status(target).run { okAt > 0 && failingSince == 0L }
    }

    suspend fun restoreFromPhone(context: Context, secret: CharArray) =
        MemoryBackup.restore(context, Uri.fromFile(BackupLedger(context).phone.newestFor(secret)), secret)

    /** [source] null = the copy inside Eagle. */
    suspend fun prepareAfterLoss(context: Context, source: Uri?, secret: CharArray) {
        val bytes = if (source == null) BackupLedger(context).phone.newestFor(secret).readBytes()
            else checkNotNull(context.contentResolver.openInputStream(source)).use(MemoryBackupSlots::boundedRead)
        try { MemoryBackup.prepareAfterLoss(context, bytes, secret) } finally { secret.fill('\u0000') }
    }
}
