package org.ecangi.agent.iaaa.radar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class OpportunityMatcherTest {
    private val values = MatchCriterion.entries.associateWith { CriterionAssessment(100, "Confirmed basis") }
    @Test fun scoreIsLocalWeightedArithmeticAndNotAProbability() {
        val result = OpportunityMatcher.assess("rev-2", MatchInput("rev-2", Eligibility.ELIGIBLE,
            values + (MatchCriterion.SKILLS to CriterionAssessment(90, "Documented"))))
        assertEquals(97.0, result.minimum, 0.0)
        assertEquals(97.0, result.maximum, 0.0)
        assertFalse(result.provisional)
    }

    @Test fun missingInformationCreatesAnExplicitRangeAndNoEligibilityAssumption() {
        val result = OpportunityMatcher.assess("rev-2", MatchInput("rev-2", Eligibility.UNKNOWN,
            values - MatchCriterion.ELIGIBILITY))
        assertEquals(80.0, result.minimum, 0.0)
        assertEquals(100.0, result.maximum, 0.0)
        assertTrue(result.provisional)
        assertEquals(setOf(MatchCriterion.ELIGIBILITY), result.unknownCriteria)
    }

    @Test fun highScoreCannotOverrideMandatoryEligibility() {
        val result = OpportunityMatcher.assess("rev-2", MatchInput("rev-2", Eligibility.INELIGIBLE, values))
        assertFalse(result.recommendable)
        assertEquals(Eligibility.INELIGIBLE, result.eligibility)
    }

    @Test fun customWeightsStayLocalAndMustSumToOneHundred() {
        val custom = MatchWeights(MatchCriterion.entries.associateWith {
            if (it == MatchCriterion.GEOGRAPHY) 100 else 0
        })
        val result = OpportunityMatcher.assess("rev", MatchInput("rev", Eligibility.UNKNOWN, mapOf(
            MatchCriterion.GEOGRAPHY to CriterionAssessment(75, "Documented"))), custom)
        assertEquals(75.0, result.minimum, 0.0)
        assertEquals(75.0, result.maximum, 0.0)
        assertTrue(result.provisional)
        assertThrows(IllegalArgumentException::class.java) { MatchWeights(mapOf(MatchCriterion.SKILLS to 100)) }
    }

    @Test fun oldProfileAssessmentIsInvalidatedAfterCorrection() {
        val result = OpportunityMatcher.assess("rev-2", MatchInput("rev-1", Eligibility.ELIGIBLE, values))
        assertEquals(Eligibility.UNKNOWN, result.eligibility)
        assertEquals(0.0, result.minimum, 0.0)
        assertEquals(100.0, result.maximum, 0.0)
        assertFalse(result.recommendable)
    }

    @Test fun unsupportedAndOutOfRangeFactorsAreNotTreatedAsEvidence() {
        val result = OpportunityMatcher.assess("rev-2", MatchInput("rev-2", Eligibility.ELIGIBLE,
            values + (MatchCriterion.SKILLS to CriterionAssessment(101, "invalid")) +
                (MatchCriterion.GEOGRAPHY to CriterionAssessment(100, ""))))
        assertEquals(setOf(MatchCriterion.SKILLS, MatchCriterion.GEOGRAPHY), result.unknownCriteria)
        assertTrue(result.provisional)
    }
    @Test fun rankingNeverPromotesExpiredOrIneligibleRecordOverVerifiedEligibleMatch() {
        val eligible = radarNotice().copy(officialId = "eligible", deadline = RADAR_NOW.plusSeconds(60))
        val expired = eligible.copy(officialId = "expired", deadline = RADAR_NOW.minusSeconds(1))
        val ineligible = eligible.copy(officialId = "ineligible")
        val ranked = OpportunityMatcher.rank("rev-2", RADAR_NOW, listOf(
            radarRecord(notice = expired) to MatchInput("rev-2", Eligibility.ELIGIBLE, values),
            radarRecord(notice = ineligible) to MatchInput("rev-2", Eligibility.INELIGIBLE, values),
            radarRecord(notice = eligible) to MatchInput("rev-2", Eligibility.ELIGIBLE,
                values + (MatchCriterion.SKILLS to CriterionAssessment(50, "Documented partial alignment")))))
        assertEquals("eligible", ranked.first().record.notice.officialId)
        assertEquals(RankDisposition.RECOMMEND, ranked.first().disposition)
        assertEquals(RankDisposition.EXCLUDED, ranked.single { it.record.notice.officialId == "expired" }.disposition)
        assertEquals(RankDisposition.EXCLUDED,
            ranked.single { it.record.notice.officialId == "ineligible" }.disposition)
    }

    @Test fun speculativeSignalAndUnknownDeadlineRemainReviewNotVerifiedOpenRecommendations() {
        val signal = radarNotice().copy(category = NoticeCategory.EMERGING_SIGNAL)
        val input = MatchInput("rev-2", Eligibility.ELIGIBLE, values)
        val ranked = OpportunityMatcher.rank("rev-2", RADAR_NOW, listOf(
            radarRecord(notice = signal) to input, radarRecord() to input))
        assertTrue(ranked.all { it.disposition == RankDisposition.REVIEW })
    }
}
