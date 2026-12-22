package org.ecangi.agent.iaaa.radar

import java.time.Instant

private const val SKILLS_WEIGHT = 30
private const val FUNCTION_WEIGHT = 20
private const val ELIGIBILITY_WEIGHT = 20
private const val GOAL_WEIGHT = 15
private const val STABILITY_WEIGHT = 10
private const val GEOGRAPHY_WEIGHT = 5
private const val MAX_CRITERION = 100

/** Initial weights from OR-001; the score is alignment, never a probability of success. */
internal enum class MatchCriterion(val weight: Int) {
    SKILLS(SKILLS_WEIGHT), FUNCTION(FUNCTION_WEIGHT), ELIGIBILITY(ELIGIBILITY_WEIGHT),
    GOAL(GOAL_WEIGHT), STABILITY(STABILITY_WEIGHT), GEOGRAPHY(GEOGRAPHY_WEIGHT)
}

internal data class MatchWeights(val values: Map<MatchCriterion,
    Int> = MatchCriterion.entries.associateWith { it.weight }) {
    init {
        require(values.keys == MatchCriterion.entries.toSet() &&
            values.values.all { it in 0..MAX_CRITERION } && values.values.sum() == MAX_CRITERION)
    }

    operator fun get(criterion: MatchCriterion): Int = values.getValue(criterion)
}

internal enum class Eligibility { ELIGIBLE, INELIGIBLE, UNKNOWN }
internal data class CriterionAssessment(val value: Int, val explanation: String)
internal data class MatchInput(
    val profileRevision: String,
    val eligibility: Eligibility,
    val criteria: Map<MatchCriterion, CriterionAssessment>
)

internal data class MatchRange(
    val minimum: Double,
    val maximum: Double,
    val eligibility: Eligibility,
    val unknownCriteria: Set<MatchCriterion>,
    val explanations: Map<MatchCriterion, String>
) {
    val provisional: Boolean get() = eligibility == Eligibility.UNKNOWN || unknownCriteria.isNotEmpty()
    val recommendable: Boolean get() = eligibility == Eligibility.ELIGIBLE && !provisional
}

internal enum class RankDisposition { RECOMMEND, REVIEW, EXCLUDED }
internal data class RankedOpportunity(
    val record: OpportunityRecord,
    val match: MatchRange,
    val disposition: RankDisposition
)

/** Only fresh, evidence-backed criterion assessments contribute. Missing inputs are an explicit range. */
internal object OpportunityMatcher {
    fun assess(currentProfileRevision: String, input: MatchInput, weights: MatchWeights = MatchWeights()): MatchRange {
        val fresh = currentProfileRevision.isNotBlank() && currentProfileRevision == input.profileRevision
        val accepted = if (fresh) input.criteria.filterValues {
            it.value in 0..MAX_CRITERION && it.explanation.isNotBlank()
        } else emptyMap()
        val missing = MatchCriterion.entries.toSet() - accepted.keys
        val earned = accepted.entries.sumOf { (factor, assessment) ->
            weights[factor] * assessment.value
        } / MAX_CRITERION.toDouble()
        val remaining = missing.sumOf { weights[it] }
        val eligibility = if (fresh) input.eligibility else Eligibility.UNKNOWN
        return MatchRange(earned, earned + remaining, eligibility, missing, accepted.mapValues { it.value.explanation })
    }
    fun rank(
        currentProfileRevision: String,
        now: Instant,
        items: List<Pair<OpportunityRecord, MatchInput>>,
        weights: MatchWeights = MatchWeights()
    ): List<RankedOpportunity> = items.map { (record, input) ->
        val match = assess(currentProfileRevision, input, weights)
        val disposition = when {
            record.decision == OwnerDecision.REJECTED || record.decision == OwnerDecision.APPLIED ||
                record.opening(now) == Opening.EXPIRED || match.eligibility == Eligibility.INELIGIBLE ->
                RankDisposition.EXCLUDED
            record.opening(now) == Opening.OPEN && match.recommendable -> RankDisposition.RECOMMEND
            else -> RankDisposition.REVIEW
        }
        RankedOpportunity(record, match, disposition)
    }.sortedWith(compareBy<RankedOpportunity> { it.disposition }
        .thenByDescending { it.match.minimum }
        .thenByDescending { it.match.maximum }
        .thenBy { it.record.notice.deadline ?: Instant.MAX }
        .thenBy { it.record.notice.publisher }
        .thenBy { it.record.notice.title })
}
