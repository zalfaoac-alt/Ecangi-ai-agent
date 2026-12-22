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
            val geography = if (safe.verification == Verification.CONFIRMED && !selected.isNullOrBlank() &&
                location?.split(',')?.any { it.trim().equals(selected, ignoreCase = true) } == true) {
                mapOf(MatchCriterion.GEOGRAPHY to CriterionAssessment(
                    FULL_ALIGNMENT, "Official country matches explicit owner setting"))
            } else emptyMap()
            val professional = if (safe.verification == Verification.CONFIRMED)
                professionalAlignment(safe.notice.title, profile) else emptyMap()
            safe to MatchInput(revision, Eligibility.UNKNOWN, geography + professional)
        }
        return OpportunityMatcher.rank(revision, now, inputs, config?.weights ?: MatchWeights())
    }
    /** Literal title evidence is a provisional signal, never proof of eligibility or skills. */
    private fun professionalAlignment(title: String, profile: ConfirmedProfile?): Map<MatchCriterion, CriterionAssessment> {
        val terms = tokens(title)
        if (terms.isEmpty()) return emptyMap()
        val matching = profile?.facts.orEmpty().filter { fact ->
            fact.sourceId.isNotBlank() && terms.any { it in tokens(fact.value) }
        }
        if (matching.isEmpty()) return emptyMap()
        val shared = matching.flatMap { tokens(it.value) }.toSet().intersect(terms)
        val value = shared.size * FULL_ALIGNMENT / terms.size
        return mapOf(MatchCriterion.FUNCTION to CriterionAssessment(value,
            "Literal title overlap: " + shared.sorted().joinToString(", ") +
                "; confirmed references: " + matching.joinToString(", ") { it.sourceId }))
    }

    private fun tokens(value: String): Set<String> = Regex("[\\\\p{L}\\\\p{N}]+")
        .findAll(value.lowercase(java.util.Locale.ROOT)).map { it.value }.filter { it.length > 2 }.toSet()
}
