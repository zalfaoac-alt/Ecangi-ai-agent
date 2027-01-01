package org.ecangi.agent.iaaa.promises

import java.time.Instant

/** The daily summary, built on the phone from the saved register. */
internal data class CommitmentBriefing(
    val late: List<PromiseRecord>, val today: List<PromiseRecord>, val soon: List<PromiseRecord>,
    val waiting: List<PromiseRecord>, val blocked: List<PromiseRecord>, val review: List<PromiseRecord>,
    val conflicts: List<CommitmentConflicts.Conflict>, val first: List<CommitmentPriority.Ranked>,
    /** Sources that were not fully checked, so a short briefing is not taken for a quiet day. */
    val unchecked: Set<CommitmentSource>
) {
    val empty: Boolean get() = late.isEmpty() && today.isEmpty() && soon.isEmpty() && waiting.isEmpty() &&
        blocked.isEmpty() && review.isEmpty() && conflicts.isEmpty() && unchecked.isEmpty()

    companion object {
        private const val AHEAD_DAYS = 7L
        private const val TOP = 3
        private val whole = setOf(SourceOutcome.OK, SourceOutcome.OFF, SourceOutcome.NEVER)

        /** WhatsApp is only read when he opens it, so "in part" is its normal state and not a gap to report. */
        private fun complete(source: CommitmentSource, last: SourceReport): Boolean = last.outcome in whole ||
            source == CommitmentSource.WHATSAPP && last.outcome == SourceOutcome.PARTIAL

        /** Once a day, from the owner's chosen hour on. A phone that was off gets it when it wakes the same day. */
        fun due(state: CommitmentState, now: Long): Boolean {
            val local = Instant.ofEpochMilli(now).atZone(PromiseDueDate.beirut)
            return state.settings.briefing && local.hour >= state.settings.briefingHour &&
                state.briefedOn != local.toLocalDate().toString()
        }

        fun of(
            rows: List<PromiseRecord>, conflicts: List<CommitmentConflicts.Conflict>, state: CommitmentState, now: Long
        ): CommitmentBriefing {
            val today = CommitmentLifecycle.today(now)
            val byId = rows.associateBy { it.id }
            val ranked = CommitmentPriority.rank(rows, now)
            val open = ranked.map { it.row }
            return CommitmentBriefing(
                late = open.filter { row -> row.due?.let { it < today } == true },
                today = open.filter { it.due == today },
                soon = open.filter { row -> row.due?.let { it > today && it <= today.plusDays(AHEAD_DAYS) } == true },
                waiting = open.filter { it.kind == PromiseKind.OWED_TO_OWNER && it.due == null && !it.needsReview },
                blocked = open.filter { CommitmentLinks.block(it, byId).blocked },
                review = open.filter { it.needsReview || CommitmentLifecycle.trackOf(it).suggestion != null },
                conflicts = conflicts, first = ranked.take(TOP),
                unchecked = state.reports.filter { !complete(it.key, it.value) }.keys.filterTo(linkedSetOf()) {
                    state.settings.allows(it)
                })
        }
    }
}
