package org.ecangi.agent.iaaa.promises

import java.time.Instant
import java.time.LocalDate

/** The only place that moves a commitment from one stage to another. Every move keeps its author and evidence. */
internal object CommitmentLifecycle {
    const val MAX_HISTORY = 60
    private val dated = setOf(CommitmentStage.CONFIRMED, CommitmentStage.ACTIVE, CommitmentStage.WAITING,
        CommitmentStage.PARTIAL, CommitmentStage.RENEGOTIATED)

    /** One requested move. */
    data class Move(
        val stage: CommitmentStage, val by: CommitmentActor, val at: Long, val proof: CommitmentProof? = null,
        val due: LocalDate? = null,
        /** The next round of a repeating commitment: the one move that reopens a finished record by itself. */
        val newRound: Boolean = false
    )

    fun today(now: Long): LocalDate = Instant.ofEpochMilli(now).atZone(PromiseDueDate.beirut).toLocalDate()

    /** The track of [row]; an older row without one gets the state its saved fields already show. */
    fun trackOf(row: PromiseRecord): CommitmentTrack = row.track ?: CommitmentTrack(
        stage = openingStage(row), grounding = groundingOf(row),
        origin = CommitmentOrigin(sentAt = row.createdAt),
        timing = CommitmentTiming(verified = row.due != null)
    )

    private fun groundingOf(row: PromiseRecord): CommitmentGrounding =
        if (row.needsReview) CommitmentGrounding.AMBIGUOUS else CommitmentGrounding.PROBABLE

    private fun openingStage(row: PromiseRecord): CommitmentStage = when {
        row.status == PromiseStatus.DONE -> CommitmentStage.FULFILLED
        row.status == PromiseStatus.DISMISSED -> CommitmentStage.DISMISSED
        row.needsReview -> CommitmentStage.PROPOSED
        else -> running(row.kind)
    }

    /** An accepted commitment: his own is active, the other side's is waited for. */
    fun running(kind: PromiseKind): CommitmentStage =
        if (kind == PromiseKind.OWED_BY_OWNER) CommitmentStage.ACTIVE else CommitmentStage.WAITING

    /** Applies [move], or returns the row unchanged when it is not allowed. */
    fun apply(row: PromiseRecord, move: Move): PromiseRecord {
        val track = trackOf(row)
        val allowed = move.by == CommitmentActor.OWNER || move.newRound ||
            !track.stage.closed && (move.by == CommitmentActor.ENGINE || move.proof != null)
        val same = track.stage == move.stage && (move.due == null || move.due == row.due)
        if (!allowed || same && move.by != CommitmentActor.OWNER) return row
        val next = track.version + 1
        val change = CommitmentChange(next, move.at, move.stage, move.by, move.proof, move.due)
        val grounding = if (move.by == CommitmentActor.OWNER) CommitmentGrounding.CONFIRMED else track.grounding
        // A move settles the open question it answers; a clock move (overdue) leaves it for the owner.
        val question = track.suggestion.takeIf { move.by == CommitmentActor.ENGINE }
        val updated = track.copy(version = next, stage = move.stage, grounding = grounding, suggestion = question,
            history = trimmed(track.history + change), draft = "")
        return row.copy(status = statusOf(move.stage), due = move.due ?: row.due,
            evidenceDate = row.evidenceDate.takeIf { move.due == null || move.due == it },
            needsReview = row.needsReview && move.by == CommitmentActor.ENGINE, track = updated)
    }

    /** The first change stays (where the record began) and the newest ones after it. */
    private fun trimmed(history: List<CommitmentChange>): List<CommitmentChange> =
        if (history.size <= MAX_HISTORY) history else history.take(1) + history.takeLast(MAX_HISTORY - 1)

    fun statusOf(stage: CommitmentStage): PromiseStatus = when (stage) {
        CommitmentStage.FULFILLED -> PromiseStatus.DONE
        CommitmentStage.CANCELLED, CommitmentStage.DISMISSED -> PromiseStatus.DISMISSED
        else -> PromiseStatus.OPEN
    }

    /** Clock-only changes: an accepted dated commitment becomes overdue the day after its date. */
    fun tick(row: PromiseRecord, now: Long): PromiseRecord {
        val track = trackOf(row)
        val base = if (row.track == null) row.copy(track = track) else row
        val late = row.due?.isBefore(today(now)) == true && track.stage in dated
        return if (late) apply(base, Move(CommitmentStage.OVERDUE, CommitmentActor.ENGINE, now)) else base
    }

    /** Next date of a repeating commitment that was just fulfilled, always after [today]. */
    fun nextRound(row: PromiseRecord, today: LocalDate): LocalDate? {
        val start = row.due
        val step: ((LocalDate) -> LocalDate)? = when (trackOf(row).timing.repeat) {
            CommitmentRepeat.NONE -> null
            CommitmentRepeat.DAILY -> { day -> day.plusDays(1) }
            CommitmentRepeat.WEEKLY -> { day -> day.plusWeeks(1) }
            CommitmentRepeat.MONTHLY -> { day -> day.plusMonths(1) }
        }
        return if (start == null || step == null) null
        else generateSequence(step(start), step).first { it.isAfter(today) }
    }
}
