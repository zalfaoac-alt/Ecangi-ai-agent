package org.ecangi.agent.iaaa.promises

import android.content.Context
import org.ecangi.agent.R
import org.ecangi.agent.cleanv2.AppLanguage
import org.ecangi.agent.iaaa.notice.Notice
import org.ecangi.agent.iaaa.notice.NoticeKind
import org.ecangi.agent.iaaa.notice.NoticeOutcome
import org.ecangi.agent.iaaa.notice.NoticePlace
import org.ecangi.agent.iaaa.notice.Notices

/** Posts one grouped alert or the daily briefing. On the lock screen it says only that there is something. */
internal class CommitmentAlerts(private val context: Context) {
    private val wording = wording(context)

    fun alert(notices: List<CommitmentNotices.Notice>, conflicts: List<CommitmentConflicts.Conflict>): Boolean {
        val lines = notices.map(wording::notice) + conflicts.map(wording::conflict)
        return post(ALERT, wording.say(R.string.commit_alert_title), lines.joinToString("\n"))
    }

    fun briefing(value: CommitmentBriefing): Boolean =
        post(BRIEFING, wording.say(R.string.commit_brief_title), wording.briefing(value), NoticeKind.PROMISES_BRIEF)

    fun trouble(problems: Set<CommitmentHealth.Problem>): Boolean = post(TROUBLE,
        wording.say(R.string.commit_health_title), problems.joinToString("\n", transform = { wording.problem(it) }))

    /** Switched off by him in Eagle counts as told: the engine must not call it a fault of the phone. */
    private fun post(told: Pair<String, Int>, title: String, body: String, kind: NoticeKind = NoticeKind.PROMISES) =
        Notices.post(context, Notice(kind, told.first, title, body, NoticePlace.PROMISES, id = told.second))
            .outcome != NoticeOutcome.BLOCKED

    companion object {
        private val ALERT = "promises:alert" to 7011
        private val BRIEFING = "promises:briefing" to 7012
        private val TROUBLE = "promises:trouble" to 7013

        fun wording(context: Context): CommitmentWording =
            CommitmentWording { AppLanguage.localized(context).getString(it) }

        /** Stop, or the module switched off: what was shown is withdrawn. */
        fun withdraw(context: Context) =
            listOf(ALERT, BRIEFING, TROUBLE).forEach { Notices.withdraw(context, it.first, it.second) }
    }
}
