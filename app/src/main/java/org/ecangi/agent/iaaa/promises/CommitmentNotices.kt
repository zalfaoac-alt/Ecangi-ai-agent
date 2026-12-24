package org.ecangi.agent.iaaa.promises

import java.time.temporal.ChronoUnit

/** Decides what deserves an alert now. Each thing is said once per reason and date; finished items never speak. */
internal object CommitmentNotices {
    enum class Kind { DUE_SOON, DUE_TODAY, OVERDUE, STILL_OVERDUE, LONG_OVERDUE, NO_ANSWER, CHANGE_FOUND, NEW_FOUND }

    data class Notice(val row: PromiseRecord, val kind: Kind) {
        /** A new date makes a new key, so a moved deadline is announced again and an old one never is. */
        val mark: String get() = kind.name + change() + ":" + (row.due?.toString() ?: "-")

        /** Each different change that was found is its own question. */
        private fun change(): String = CommitmentLifecycle.trackOf(row).suggestion?.takeIf { kind == Kind.CHANGE_FOUND }
            ?.let { "/" + CommitmentReconciler.mark(it.proof.messageId, it.stage) }.orEmpty()
    }

    private const val STILL_DAYS = 3L
    private const val LONG_DAYS = 7L
    private const val SILENT_DAYS = 7L
    private const val MOST_MARKS = 50
    const val MAX_PER_ALERT = 6

    fun plan(rows: List<PromiseRecord>, settings: CommitmentSettings, now: Long): List<Notice> =
        CommitmentPriority.rank(rows, now).mapNotNull { ranked ->
            val row = ranked.row
            val awake = CommitmentLifecycle.trackOf(row).snoozedUntil <= now
            kind(row, settings, now)?.let { Notice(row, it) }?.takeIf { awake && !said(it) }
        }

    private fun said(notice: Notice): Boolean =
        notice.mark in CommitmentLifecycle.trackOf(notice.row).alerts

    private fun kind(row: PromiseRecord, settings: CommitmentSettings, now: Long): Kind? {
        val track = CommitmentLifecycle.trackOf(row)
        val left = row.due?.let { ChronoUnit.DAYS.between(CommitmentLifecycle.today(now), it) }
        val waited = ChronoUnit.DAYS.between(CommitmentLifecycle.today(track.origin.sentAt),
            CommitmentLifecycle.today(now))
        return when {
            track.suggestion != null -> Kind.CHANGE_FOUND
            track.stage == CommitmentStage.CONDITIONAL -> null
            left != null && left < 0 -> late(-left, settings.escalate)
            left == 0L -> Kind.DUE_TODAY
            left != null && left <= settings.daysBefore -> Kind.DUE_SOON
            track.stage == CommitmentStage.PROPOSED -> Kind.NEW_FOUND
            left == null && row.kind == PromiseKind.OWED_TO_OWNER && waited >= SILENT_DAYS -> Kind.NO_ANSWER
            else -> null
        }
    }

    /** At most three alerts for one missed date: the first day, the third and the seventh. */
    private fun late(days: Long, escalate: Boolean): Kind = when {
        escalate && days >= LONG_DAYS -> Kind.LONG_OVERDUE
        escalate && days >= STILL_DAYS -> Kind.STILL_OVERDUE
        else -> Kind.OVERDUE
    }

    /** Records that these were delivered. Marks of other dates are dropped, so the list never grows. */
    fun delivered(rows: List<PromiseRecord>, sent: List<Notice>, now: Long): List<PromiseRecord> {
        val marks = sent.associate { it.row.id to it.mark }
        return rows.map { row ->
            val mark = marks[row.id]
            if (mark == null) row else {
                val track = CommitmentLifecycle.trackOf(row)
                val current = track.alerts.filterKeys { it.substringAfter(':') == mark.substringAfter(':') }
                val kept = current.entries.sortedBy { it.value }.takeLast(MOST_MARKS).associate { it.key to it.value }
                row.copy(track = track.copy(alerts = kept + (mark to now)))
            }
        }
    }
}
