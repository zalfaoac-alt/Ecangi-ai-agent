package org.ecangi.agent.iaaa.radar

import java.time.Instant

/** Local evidence only. Geographic alignment can be proven by the owner's explicit country selection;
 * all other missing criteria stay unknown until authoritative assessments are available.
 */
internal object RadarRanker {
    private const val FULL_ALIGNMENT = 100
    fun rank(state: RadarState, profile: ConfirmedProfile?, now: Instant,
             providerId: String = ""): List<RankedOpportunity> {
        val config = state.config
        val revision = profile?.revision?.takeIf(String::isNotBlank) ?: "explicit-settings"
        val inputs = state.records.map { record ->
            val current = record.scan == state.scanSerial && record.lastVerified != null &&
                record.lastVerified == state.lastScanAt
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
                professionalAlignment(safe, config, profile, providerId) else emptyMap()
            safe to MatchInput(revision, Eligibility.UNKNOWN, geography + professional)
        }
        return OpportunityMatcher.rank(revision, now, inputs, config?.weights ?: MatchWeights())
    }
    /** No shared-word heuristic can distinguish negation, attribution or a different profession. */
    private fun professionalAlignment(record: OpportunityRecord, config: RadarConfig?, profile: ConfirmedProfile?,
                                      providerId: String): Map<MatchCriterion, CriterionAssessment> {
        val assessment = RadarSemanticMatcher.current(record, config, profile, providerId)
        if (assessment != null) return if (assessment.verdict == ProfessionalVerdict.ALIGNED) {
            val fact = profile?.facts?.singleOrNull { it.id == assessment.factId } ?: return emptyMap()
            mapOf(MatchCriterion.FUNCTION to CriterionAssessment(FULL_ALIGNMENT,
                "Provisional semantic function alignment; confirmed reference: ${fact.sourceId}"))
        } else emptyMap()
        val title = record.notice.title.trim()
        if (title.split(Regex("\\s+")).size < 2) return emptyMap()
        val exact = profile?.facts.orEmpty().filter {
            it.sourceId.isNotBlank() && it.value.trim().equals(title, ignoreCase = true)
        }
        if (exact.isEmpty()) return emptyMap()
        return mapOf(MatchCriterion.FUNCTION to CriterionAssessment(FULL_ALIGNMENT,
            "Exact profile title, not proof of qualifications; confirmed references: " +
                exact.joinToString(", ") { it.sourceId }))
    }
}
