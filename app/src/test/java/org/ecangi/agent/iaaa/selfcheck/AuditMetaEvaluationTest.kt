package org.ecangi.agent.iaaa.selfcheck

import kotlinx.coroutines.CancellationException
import org.ecangi.agent.iaaa.selfcheck.AuditDecision.Verdict
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class AuditMetaEvaluationTest {
    @Test fun seededGroundTruthCapturesEveryDeclaredCriticalMutantAndDoesNotConfuseGapsWithPass() {
        val summary = AuditMetaEvaluation.seeded()
        assertTrue(summary.criticalExpected >= 5)
        assertEquals(14, summary.criticalExpected)
        assertEquals(AuditMetaEvaluation.Confusion(18, 3, 0, 0, 2), summary.confusion)
        assertEquals(summary.criticalExpected, summary.criticalCaught)
        assertEquals(0, summary.confusion.falsePositive)
        assertEquals(0, summary.confusion.falseNegative)
        assertTrue(summary.confusion.trueNegative >= 2)
        assertTrue(summary.rows.any { it.id == "broken-trace" && it.observed == Verdict.INSUFFICIENT_EVIDENCE })
        assertTrue(summary.rows.any { it.id == "inapplicable-rule" && it.observed == Verdict.NOT_APPLICABLE })
        assertEquals(AuditMetaEvaluation.State.COMPLETE, summary.state)
    }

    @Test fun aMissedCriticalMutantAndAnEvaluatorCrashCannotYieldAGreenMetaAudit() {
        val missed = AuditMetaEvaluation.measure(listOf(
            AuditMetaEvaluation.Probe("known-violation", Verdict.FAIL, critical = true) { Verdict.PASS }
        ))
        assertEquals(AuditMetaEvaluation.State.CRITICAL_MISS, missed.state)
        assertEquals(1, missed.confusion.falseNegative)
        val crashed = AuditMetaEvaluation.measure(listOf(
            AuditMetaEvaluation.Probe("broken-evaluator", Verdict.PASS) { error("synthetic witness, do not export") }
        ))
        assertEquals(AuditMetaEvaluation.State.INCOMPLETE_AUDIT, crashed.state)
        assertEquals(1, crashed.errors)
        assertFalse(crashed.toString().contains("synthetic witness"))
        assertThrows(CancellationException::class.java) {
            AuditMetaEvaluation.measure(listOf(AuditMetaEvaluation.Probe("cancel", Verdict.PASS) {
                throw CancellationException()
            }))
        }
    }
}
