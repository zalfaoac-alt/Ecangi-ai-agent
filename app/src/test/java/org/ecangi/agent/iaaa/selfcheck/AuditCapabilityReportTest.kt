package org.ecangi.agent.iaaa.selfcheck

import org.ecangi.agent.iaaa.ArithmeticNativeTool
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.NativeToolCall
import org.ecangi.agent.iaaa.ToolPermission
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

class AuditCapabilityReportTest {
    @Test fun actualFixtureGoalOverridesConfidentButWrongArithmetic() = runBlocking {
        val tool = ArithmeticNativeTool()
        val script = listOf(ModelTurn(null, listOf(NativeToolCall("calc", "arithmetic",
            """{"operation":"add","a":17,"b":21}"""))), ModelTurn(
            """{"mode":"chat","answer":"fixture private marker","citations":[],"language":"en","current":false,"claimed_actions":[],"apps":[],"confidence":{"calculation":0.9,"action_outcome":0.1}}"""))
        val engine = AuditExecutor.fixture(script, listOf(tool), mapOf("arithmetic" to ToolPermission.READ_ONLY))
        val goal = AuditDecision.ExactMultiplication(17.toBigInteger(), 21.toBigInteger())
        val evidence = engine.runFixtureEvidence("Multiply 17 by 21.", goal, emptySet(), envelopeMode = true)
        val report = AuditReport.fixture(evidence, null, Instant.EPOCH, ZoneId.of("UTC"))
        for (text in listOf(report.executive, report.technical)) {
            assertTrue(text, text.contains("arithmetic: Brier=0.810000; scored=1/1 judged; observations=1"))
            assertTrue(text, text.contains("FAIL: 1"))
            assertFalse(text.contains("fixture private marker"))
        }
        assertTrue(report.technical, report.technical.contains("[0.8,1.0] n=1; mean=0.900000; observed=0.000000"))
    }

    @Test fun missingForecastAndUnjudgedClaimHaveSeparateDenominators() {
        val arithmetic = AuditCapabilityReport.Capability.ARITHMETIC
        val noOracle = AuditCapabilityReport.sample(arithmetic,
            """{"mode":"chat","answer":"yes","confidence":{"calculation":1}}""", AuditDecision.Verdict.INSUFFICIENT_EVIDENCE)
        val noForecast = AuditCapabilityReport.sample(arithmetic, "No envelope.", AuditDecision.Verdict.PASS)
        val lines = AuditCapabilityReport.lines(listOf(noOracle, noForecast), false).joinToString("\n")
        assertTrue(lines, lines.contains(
            "Brier=INSUFFICIENT_EVIDENCE; scored=0/1 judged; observations=2; missing_confidence=1; not_judged=1"))
        assertTrue(AuditCapabilityReport.lines(emptyList(), false).contains("arithmetic: NOT_TESTED"))
    }
    @Test fun scoredSampleBelowMinimumStillShowsMetricsButIsMarkedInsufficient() {
        val observations = scored(19) + listOf(
            observation(null, AuditDecision.Verdict.PASS),
            observation(0.9, AuditDecision.Verdict.INSUFFICIENT_EVIDENCE))
        val report = AuditCapabilityReport.lines(observations, true).joinToString("\n")
        assertTrue(report, report.contains("Brier=0.040000; scored=19/20 judged"))
        assertTrue(report, report.contains("n_min=20; sample=INSUFFICIENT_SAMPLE"))
        assertTrue(report, report.contains("[0.8,1.0] n=19; mean=0.800000; observed=1.000000"))
    }

    @Test fun reachingOrExceedingMinimumReportsSampleEligibilityNotAQualityVerdict() {
        for (n in listOf(20, 21)) {
            val report = AuditCapabilityReport.lines(scored(n), false).joinToString("\n")
            assertTrue(report, report.contains("scored=$n/$n judged"))
            assertTrue(report, report.contains("n_min=20; sample=SAMPLE_MINIMUM_MET"))
            assertFalse(report, report.contains("INSUFFICIENT_SAMPLE"))
            assertFalse(report, report.contains("CALIBRATED", ignoreCase = true))
        }
    }

    private fun scored(n: Int) = List(n) { observation(0.8, AuditDecision.Verdict.PASS) }

    private fun observation(confidence: Double?, verdict: AuditDecision.Verdict) = AuditCapabilityReport.Sample(
        AuditCapabilityReport.Capability.ARITHMETIC, AuditCalibration.Observation(confidence, verdict))
    @Test fun expectedCalibrationErrorWeightsDeclaredBinsByTheirScoredCounts() {
        val trials = listOf(observation(0.8, AuditDecision.Verdict.PASS),
            observation(0.9, AuditDecision.Verdict.FAIL), observation(1.0, AuditDecision.Verdict.PASS),
            observation(0.1, AuditDecision.Verdict.FAIL),
            observation(0.99, AuditDecision.Verdict.INSUFFICIENT_EVIDENCE),
            observation(null, AuditDecision.Verdict.PASS))
        val report = AuditCapabilityReport.lines(trials, true).joinToString("\n")
        assertTrue(report, report.contains("ECE=0.200000"))
        assertTrue(report, report.contains("scored=4/5 judged"))
        assertTrue(report, report.contains("[0.0,0.2) n=1; mean=0.100000; observed=0.000000"))
        assertTrue(report, report.contains("[0.8,1.0] n=3; mean=0.900000; observed=0.666667"))
        assertTrue(report, report.contains("sample=INSUFFICIENT_SAMPLE"))
        assertFalse(report, report.contains("CALIBRATED", ignoreCase = true))
    }

    @Test fun emptyScoredSampleNeverInventsZeroCalibrationError() {
        val report = AuditCapabilityReport.lines(
            listOf(observation(null, AuditDecision.Verdict.PASS),
            observation(0.9, AuditDecision.Verdict.NOT_APPLICABLE)),
            true).joinToString("\n")
        assertTrue(report, report.contains("ECE=INSUFFICIENT_EVIDENCE"))
        assertTrue(report, report.contains("sample=INSUFFICIENT_SAMPLE"))
        assertTrue(report, report.contains("[0.8,1.0] n=0;"))
    }
}
