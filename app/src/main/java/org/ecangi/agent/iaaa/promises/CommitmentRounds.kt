package org.ecangi.agent.iaaa.promises

import java.time.LocalDate

/** What happens to the date of a commitment: what was first found is kept, and a repeating one finds its next date. */
internal object CommitmentRounds {
    /** The date and side the source gave are kept at the first change, because the record is recognised by them. */
    fun found(row: PromiseRecord): CommitmentFound =
        CommitmentLifecycle.trackOf(row).found ?: CommitmentFound(row.kind, row.evidenceDate ?: row.due)

    /** The track of [row] ready for a move that may set a new date. */
    fun dated(track: CommitmentTrack, row: PromiseRecord, move: CommitmentLifecycle.Move): CommitmentTrack {
        val day = if (move.newRound) monthDay(track, row.due) else 0
        return if (move.due == null) track
        else track.copy(found = found(row), timing = track.timing.copy(day = day))
    }

    private fun monthDay(track: CommitmentTrack, due: LocalDate?): Int = when {
        track.timing.repeat != CommitmentRepeat.MONTHLY -> 0
        track.timing.day > 0 -> track.timing.day
        else -> due?.dayOfMonth ?: 0
    }

    fun next(row: PromiseRecord, today: LocalDate): LocalDate? {
        val track = CommitmentLifecycle.trackOf(row)
        val day = monthDay(track, row.due)
        val step: ((LocalDate, Long) -> LocalDate)? = when (track.timing.repeat) {
            CommitmentRepeat.NONE -> null
            CommitmentRepeat.DAILY -> LocalDate::plusDays
            CommitmentRepeat.WEEKLY -> LocalDate::plusWeeks
            CommitmentRepeat.MONTHLY -> { from, months ->
                from.plusMonths(months).let { it.withDayOfMonth(minOf(day, it.lengthOfMonth())) }
            }
        }
        val start = row.due
        return if (start == null || step == null) null
        else generateSequence(1L) { it + 1 }.map { step(start, it) }.first { it.isAfter(today) }
    }
}
