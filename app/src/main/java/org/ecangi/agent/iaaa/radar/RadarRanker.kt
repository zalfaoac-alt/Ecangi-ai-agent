package org.ecangi.agent.iaaa.radar

import java.time.Instant

/** Local evidence only. Geographic alignment can be proven by the owner's explicit country selection;
 * all other missing criteria stay unknown until authoritative assessments are available.
 */
internal object RadarRanker {
    private const val FULL_ALIGNMENT = 100
    fun rank(state: RadarState, profile: ConfirmedProfile?, now: Instant): List<RankedOpportunity> {
        val config = state.config
        val revision = profile?.revision?.takeIf(String::isNotBlank) ?: "explicit-settings"
        val inputs = state.records.map { record ->
            val current = record.lastVerified != null && record.lastVerified == state.lastScanAt
            val safe = if (current || record.verification != Verification.CONFIRMED) record
                else record.copy(verification = Verification.PARTIAL)
            val location = safe.notice.location
            val selected = config?.country?.trim()
            val criteria = if (safe.verification == Verification.CONFIRMED && !selected.isNullOrBlank() &&
                location?.split(',')?.any { it.trim().equals(selected, ignoreCase = true) } == true) {
                mapOf(MatchCriterion.GEOGRAPHY to CriterionAssessment(
                    FULL_ALIGNMENT, "Official country matches explicit owner setting"))
            } else emptyMap()
            safe to MatchInput(revision, Eligibility.UNKNOWN, criteria)
        }
        return OpportunityMatcher.rank(revision, now, inputs, config?.weights ?: MatchWeights())
    }
}
