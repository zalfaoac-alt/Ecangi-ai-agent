package org.ecangi.agent.iaaa.deepmemory

import android.content.Context
import org.ecangi.agent.R
import org.ecangi.agent.iaaa.notice.Notice
import org.ecangi.agent.iaaa.notice.NoticeKind
import org.ecangi.agent.iaaa.notice.NoticePlace
import org.ecangi.agent.iaaa.notice.Notices

/** Copies that keep failing are said outside the app too. The notice names no memory and no place. */
internal object BackupAlert {
    private const val KEY = "backup"
    private const val ID = 9071

    /** Pure: when each fault began; protection he never asked for is not a fault. */
    fun faults(problem: BackupProblem?, since: Long, targets: Collection<TargetStatus>): List<Long> =
        targets.map { it.failingSince } + if (problem == null || problem == BackupProblem.NO_CREDENTIAL) 0L else since

    /** Is any copy failing now? */
    fun failing(context: Context): Boolean = BackupLedger(context).let { ledger ->
        faults(ledger.problem, ledger.problemSince, BackupTarget.entries.map(ledger::status)).any { it > 0 }
    }

    fun postIfDue(context: Context, ledger: BackupLedger, now: Long = System.currentTimeMillis()) {
        val faults = faults(ledger.problem, ledger.problemSince, BackupTarget.entries.map(ledger::status))
        if (!RecoveryReadiness.shouldAlert(faults, ledger.alertedAt, now)) return
        val said = Notices.post(context, Notice(
            NoticeKind.BACKUP, KEY, context.getString(R.string.recovery_alert_title),
            context.getString(R.string.recovery_alert_text), NoticePlace.BACKUP, id = ID))
        // A notice that Android refused is owed to him still: the next check says it again.
        if (!said.delivered) return
        ledger.alertedAt = now
    }
}
