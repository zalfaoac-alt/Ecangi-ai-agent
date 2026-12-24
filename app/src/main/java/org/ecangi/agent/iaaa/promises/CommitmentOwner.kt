package org.ecangi.agent.iaaa.promises

import java.time.Duration
import java.time.LocalDate

/** The owner's own decisions about a commitment. They always win over evidence and stay in its history. */
internal object CommitmentOwner {
    enum class Action {
        CONFIRM, DONE, PARTIAL, CANCELLED, DISPUTED, NOT_A_COMMITMENT, NEW_DATE, SNOOZE, ACCEPT_SUGGESTION,
        REJECT_SUGGESTION, REOPEN, IMPORTANT, NOT_IMPORTANT, WRONG_SIDE
    }

    /** One decision; [due] is used by a new date and [snoozeDays] by a snooze. */
    data class Decision(val action: Action, val at: Long, val due: LocalDate? = null, val snoozeDays: Long = 1)

    private const val MOST_REFUSED = 50
    private val direct = mapOf(
        Action.DONE to CommitmentStage.FULFILLED, Action.PARTIAL to CommitmentStage.PARTIAL,
        Action.CANCELLED to CommitmentStage.CANCELLED, Action.DISPUTED to CommitmentStage.DISPUTED,
        Action.NOT_A_COMMITMENT to CommitmentStage.DISMISSED, Action.NEW_DATE to CommitmentStage.RENEGOTIATED
    )

    fun decide(row: PromiseRecord, decision: Decision): PromiseRecord {
        val stage = direct[decision.action]
        return if (stage == null) adjust(row, decision) else move(row, stage, decision)
    }

    private fun adjust(row: PromiseRecord, decision: Decision): PromiseRecord = when (decision.action) {
        Action.CONFIRM, Action.REOPEN ->
            CommitmentLifecycle.tick(move(row, CommitmentLifecycle.running(row.kind), decision), decision.at)
        Action.ACCEPT_SUGGESTION -> accept(row, decision)
        Action.WRONG_SIDE -> otherSide(row, decision)
        else -> edit(row, decision)
    }

    private fun edit(row: PromiseRecord, decision: Decision): PromiseRecord {
        val track = CommitmentLifecycle.trackOf(row)
        val edited = when (decision.action) {
            Action.SNOOZE -> track.copy(postponed = track.postponed + 1, alerts = emptyMap(),
                snoozedUntil = decision.at + Duration.ofDays(decision.snoozeDays).toMillis())
            Action.REJECT_SUGGESTION -> track.copy(suggestion = null, refused = track.suggestion?.let {
                val mark = CommitmentReconciler.mark(it.proof.messageId, it.stage)
                (track.refused + mark).toList().takeLast(MOST_REFUSED)
            }?.toSet() ?: track.refused)
            Action.IMPORTANT -> track.copy(importance = CommitmentImportance.HIGH)
            Action.NOT_IMPORTANT -> track.copy(importance = CommitmentImportance.LOW)
            else -> track
        }
        return row.copy(track = edited)
    }

    private fun move(row: PromiseRecord, stage: CommitmentStage, decision: Decision): PromiseRecord {
        val due = decision.due.takeIf { stage == CommitmentStage.RENEGOTIATED }
        val moved = CommitmentLifecycle.apply(row,
            CommitmentLifecycle.Move(stage, CommitmentActor.OWNER, decision.at, due = due))
        val postponed = if (due == null) 0 else 1
        val track = CommitmentLifecycle.trackOf(moved)
        val kept = moved.copy(track = track.copy(postponed = track.postponed + postponed))
        return if (stage == CommitmentStage.FULFILLED) nextRound(kept, decision) else kept
    }

    /** A repeating commitment that was done opens its next round, in the same record and with its whole history. */
    private fun nextRound(done: PromiseRecord, decision: Decision): PromiseRecord {
        val next = CommitmentLifecycle.nextRound(done, CommitmentLifecycle.today(decision.at)) ?: return done
        return CommitmentLifecycle.apply(done, CommitmentLifecycle.Move(CommitmentLifecycle.running(done.kind),
            CommitmentActor.ENGINE, decision.at, due = next, newRound = true))
    }

    private fun accept(row: PromiseRecord, decision: Decision): PromiseRecord {
        val offered = CommitmentLifecycle.trackOf(row).suggestion ?: return row
        val moved = CommitmentLifecycle.apply(row, CommitmentLifecycle.Move(offered.stage, CommitmentActor.OWNER,
            decision.at, offered.proof, offered.due))
        return if (offered.stage == CommitmentStage.FULFILLED) nextRound(moved, decision) else moved
    }

    private fun otherSide(row: PromiseRecord, decision: Decision): PromiseRecord {
        val kind = if (row.kind == PromiseKind.OWED_BY_OWNER) PromiseKind.OWED_TO_OWNER else PromiseKind.OWED_BY_OWNER
        val track = CommitmentLifecycle.trackOf(row).copy(found = CommitmentRounds.found(row))
        val turned = move(row.copy(kind = kind, track = track), CommitmentLifecycle.running(kind), decision)
        return CommitmentLifecycle.tick(turned, decision.at)
    }
}
