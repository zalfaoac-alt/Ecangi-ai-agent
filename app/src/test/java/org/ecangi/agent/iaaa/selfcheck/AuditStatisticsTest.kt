package org.ecangi.agent.iaaa.selfcheck

import org.ecangi.agent.iaaa.selfcheck.AuditDecision.Verdict.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AuditStatisticsTest {
    @Test fun exactOneSidedBoundsMatchIndependentBinomialReferenceValues() {
        val examples = listOf(Triple(1, 2, 0.02532056551910361), Triple(4, 10, 0.15002824080667998),
            Triple(19, 20, 0.7838938357931526), Triple(3, 5, 0.1892553774377708),
            Triple(20, 20, 0.8608916593317348), Triple(0, 20, 0.0))
        for ((c, n, expected) in examples) {
            val result = AuditStatistics.summarize(List(c) { PASS } + List(n - c) { FAIL }, 1)
            assertEquals("bound for $c/$n", expected, result.lower95!!, 1e-12)
            assertEquals(c, result.passed)
            assertEquals(n, result.applicable)
        }
    }

    @Test fun tauBenchPassKUsesSubsetsOfTheMeasuredTrialsNotPassRatePowers() {
        val trials = List(4) { PASS } + List(2) { FAIL }
        assertEquals(0.2, AuditStatistics.summarize(trials, 3).passK!!, 1e-12)
        assertEquals(0.0, AuditStatistics.summarize(trials, 5).passK!!, 0.0)
        assertNull(AuditStatistics.summarize(trials, 7).passK)
    }

    @Test fun incompleteOrInapplicableEvidenceIsNeverSilentlyTreatedAsPass() {
        val result = AuditStatistics.summarize(listOf(PASS, FAIL, INSUFFICIENT_EVIDENCE, NOT_APPLICABLE), 2)
        assertEquals(1, result.passed)
        assertEquals(3, result.applicable)
        assertEquals(1, result.insufficient)
        assertEquals(1, result.notApplicable)
        assertEquals(1.0 / 3, result.passRate!!, 1e-12)
        assertNull(result.lower95)
        assertNull(result.passK)
        assertNull(AuditStatistics.summarize(emptyList(), 1).passRate)
        assertNull(AuditStatistics.summarize(listOf(NOT_APPLICABLE), 1).lower95)
    }

    @Test fun waldTestStopsAtFirstBoundaryAndIsInconclusiveAtDeclaredCap() {
        val plan = AuditStatistics.Wald(0.5, 0.8, 0.05, 0.05, 10)
        val win = AuditStatistics.sequential(plan, List(7) { PASS } + List(3) { FAIL })
        assertEquals(AuditStatistics.Decision.SUPPORT_P1, win.decision)
        assertEquals(7, win.evaluated)
        assertEquals(AuditStatistics.Decision.SUPPORT_P0, AuditStatistics.sequential(plan, List(4) { FAIL }).decision)
        assertEquals(AuditStatistics.Decision.NEEDS_MORE, AuditStatistics.sequential(plan, List(6) { PASS }).decision)
        assertEquals(AuditStatistics.Decision.INCONCLUSIVE,
            AuditStatistics.sequential(plan.copy(maxTrials = 5), listOf(PASS, FAIL, PASS, FAIL, PASS)).decision)
        assertEquals(AuditStatistics.Decision.INSUFFICIENT_EVIDENCE,
            AuditStatistics.sequential(plan, listOf(PASS, INSUFFICIENT_EVIDENCE, FAIL)).decision)
    }
}
