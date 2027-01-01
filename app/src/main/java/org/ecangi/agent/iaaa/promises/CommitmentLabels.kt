package org.ecangi.agent.iaaa.promises

import org.ecangi.agent.R

/** The string of each stage, reason and owner decision shown on a commitment. */
internal object CommitmentLabels {
    fun stage(value: CommitmentStage): Int = when (value) {
        CommitmentStage.PROPOSED -> R.string.commit_stage_proposed
        CommitmentStage.CONFIRMED -> R.string.commit_stage_confirmed
        CommitmentStage.CONDITIONAL -> R.string.commit_stage_conditional
        CommitmentStage.ACTIVE -> R.string.commit_stage_active
        CommitmentStage.WAITING -> R.string.commit_stage_waiting
        CommitmentStage.PARTIAL -> R.string.commit_stage_partial
        CommitmentStage.FULFILLED -> R.string.commit_stage_fulfilled
        CommitmentStage.OVERDUE -> R.string.commit_stage_overdue
        CommitmentStage.RENEGOTIATED -> R.string.commit_stage_renegotiated
        CommitmentStage.CANCELLED -> R.string.commit_stage_cancelled
        CommitmentStage.DISPUTED -> R.string.commit_stage_disputed
        CommitmentStage.DISMISSED -> R.string.commit_stage_dismissed
    }

    fun reason(value: CommitmentPriority.Reason): Int = when (value) {
        CommitmentPriority.Reason.OVERDUE -> R.string.commit_why_late
        CommitmentPriority.Reason.DUE_TODAY -> R.string.commit_why_today
        CommitmentPriority.Reason.DUE_SOON -> R.string.commit_why_soon
        CommitmentPriority.Reason.IMPORTANT -> R.string.commit_why_important
        CommitmentPriority.Reason.OWNER_LOW -> R.string.commit_why_low
        CommitmentPriority.Reason.BLOCKS_OTHERS -> R.string.commit_why_blocks
        CommitmentPriority.Reason.BLOCKED -> R.string.commit_why_blocked
        CommitmentPriority.Reason.POSTPONED -> R.string.commit_why_postponed
        CommitmentPriority.Reason.LONG_WAIT -> R.string.commit_why_long
        CommitmentPriority.Reason.DISPUTED -> R.string.commit_why_disputed
        CommitmentPriority.Reason.NEEDS_ANSWER -> R.string.commit_why_answer
        CommitmentPriority.Reason.NO_DATE -> R.string.commit_why_undated
    }

    /** The decisions offered in the card's menu, in the order he is most likely to need them. */
    val menu: List<Pair<CommitmentOwner.Action, Int>> = listOf(
        CommitmentOwner.Action.CONFIRM to R.string.commit_do_confirm,
        CommitmentOwner.Action.PARTIAL to R.string.commit_do_partial,
        CommitmentOwner.Action.NEW_DATE to R.string.commit_do_date,
        CommitmentOwner.Action.SNOOZE to R.string.commit_do_snooze,
        CommitmentOwner.Action.CANCELLED to R.string.commit_do_cancel,
        CommitmentOwner.Action.DISPUTED to R.string.commit_do_dispute,
        CommitmentOwner.Action.IMPORTANT to R.string.commit_do_important,
        CommitmentOwner.Action.NOT_IMPORTANT to R.string.commit_do_unimportant,
        CommitmentOwner.Action.WRONG_SIDE to R.string.commit_do_side
    )
}
