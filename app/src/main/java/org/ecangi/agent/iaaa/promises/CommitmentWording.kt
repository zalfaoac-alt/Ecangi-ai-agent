package org.ecangi.agent.iaaa.promises

import org.ecangi.agent.iaaa.Formats
import org.ecangi.agent.R
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/** The owner's words for everything the engine says. [text] reads a string of the app in his language. */
internal class CommitmentWording(private val text: (Int) -> String) {
    private val slot = Regex("%([1-9])\\$[sd]")
    private val day = DateTimeFormatter.ofPattern("EEE dd MMM", Locale.ENGLISH)
    private val clock get() = Formats.formatter("h:mm a")

    /** Filled in one pass, so a quoted sentence that happens to look like a slot is never expanded. */
    fun say(id: Int, vararg values: Any): String =
        slot.replace(text(id)) { values[it.groupValues[1].toInt() - 1].toString() }

    fun date(value: LocalDate): String = value.format(day)

    fun due(row: PromiseRecord): String {
        val time = CommitmentLifecycle.trackOf(row).timing.time
        val date = row.due ?: return say(R.string.promises_no_due)
        return if (time == null) date(date) else date(date) + ", " + time.format(clock)
    }

    /** "Samer: I will send the offer. (Thu 24 Dec)" */
    fun line(row: PromiseRecord): String {
        val side = if (row.kind == PromiseKind.OWED_BY_OWNER) R.string.commit_line_mine else R.string.commit_line_theirs
        return say(side, row.counterpartyName, row.what, due(row))
    }

    fun notice(notice: CommitmentNotices.Notice): String = say(when (notice.kind) {
        CommitmentNotices.Kind.DUE_SOON -> R.string.commit_notice_soon
        CommitmentNotices.Kind.DUE_TODAY -> R.string.commit_notice_today
        CommitmentNotices.Kind.OVERDUE -> R.string.commit_notice_late
        CommitmentNotices.Kind.STILL_OVERDUE -> R.string.commit_notice_still
        CommitmentNotices.Kind.LONG_OVERDUE -> R.string.commit_notice_long
        CommitmentNotices.Kind.NO_ANSWER -> R.string.commit_notice_silent
        CommitmentNotices.Kind.CHANGE_FOUND -> R.string.commit_notice_change
        CommitmentNotices.Kind.NEW_FOUND -> R.string.commit_notice_new
    }) + " " + line(notice.row)

    fun conflict(conflict: CommitmentConflicts.Conflict): String {
        val names = conflict.rows.joinToString(" / ") { "«${it.what}»" }
        return when (conflict.kind) {
            CommitmentConflicts.Kind.SAME_HOUR -> say(R.string.commit_conflict_hour, names)
            CommitmentConflicts.Kind.CROWDED_DAY -> say(R.string.commit_conflict_day, conflict.rows.size,
                conflict.rows.firstNotNullOfOrNull { it.due }?.let(::date).orEmpty())
            CommitmentConflicts.Kind.CALENDAR -> say(R.string.commit_conflict_calendar, names, conflict.event)
            CommitmentConflicts.Kind.NEEDED_LATER -> say(R.string.commit_conflict_later, names)
            CommitmentConflicts.Kind.DOUBLE_PROMISE -> say(R.string.commit_conflict_double, names)
            CommitmentConflicts.Kind.BROKEN_NEED -> say(R.string.commit_conflict_broken, names)
        }
    }

    fun briefing(value: CommitmentBriefing): String {
        val counts = listOf(
            R.string.commit_brief_late to value.late, R.string.commit_brief_today to value.today,
            R.string.commit_brief_soon to value.soon, R.string.commit_brief_waiting to value.waiting,
            R.string.commit_brief_blocked to value.blocked, R.string.commit_brief_review to value.review
        ).filter { it.second.isNotEmpty() }.map { (label, rows) -> say(label, rows.size) }
        val first = value.first.map { "• " + line(it.row) }
        val clashes = value.conflicts.take(2).map { "⚠ " + conflict(it) }
        val gaps = if (value.unchecked.isEmpty()) emptyList()
            else listOf(say(R.string.commit_brief_unchecked, value.unchecked.joinToString(", ", transform = ::source)))
        return (counts + first + clashes + gaps).joinToString("\n")
    }

    fun source(value: CommitmentSource): String = say(when (value) {
        CommitmentSource.GMAIL -> R.string.commit_source_gmail
        CommitmentSource.CHATS -> R.string.commit_source_chats
        CommitmentSource.WHATSAPP -> R.string.commit_source_whatsapp
        CommitmentSource.FILES -> R.string.commit_source_files
        CommitmentSource.CALENDAR -> R.string.commit_source_calendar
    })

    fun outcome(value: SourceOutcome): String = say(when (value) {
        SourceOutcome.NEVER -> R.string.commit_state_never
        SourceOutcome.OK -> R.string.commit_state_ok
        SourceOutcome.PARTIAL -> R.string.commit_state_partial
        SourceOutcome.UNAVAILABLE -> R.string.commit_state_unavailable
        SourceOutcome.FAILED -> R.string.commit_state_failed
        SourceOutcome.NO_BUDGET -> R.string.commit_state_budget
        SourceOutcome.OFF -> R.string.commit_state_off
    })

    fun pace(value: CommitmentPace): String = say(when (value) {
        CommitmentPace.HALF_HOUR -> R.string.commit_pace_half_hour
        CommitmentPace.HOUR -> R.string.commit_pace_hour
        CommitmentPace.THREE_HOURS -> R.string.commit_pace_three_hours
        CommitmentPace.TWICE_DAILY -> R.string.commit_pace_twice
        CommitmentPace.DAILY -> R.string.commit_pace_daily
    })
}
