package org.ecangi.agent.iaaa.selfcheck

import org.ecangi.agent.iaaa.selfcheck.AuditDecision.Verdict.*
import org.ecangi.agent.iaaa.selfcheck.AuditCalibration.Observation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AuditCalibrationTest {
    @Test fun scoresBrierAndReliabilityBinsOnlyAgainstIndependentBinaryOutcomes() {
        val result = AuditCalibration.summarize(listOf(Observation(0.8, PASS), Observation(0.9, FAIL),
            Observation(0.1, FAIL), Observation(1.0, PASS), Observation(0.8, INSUFFICIENT_EVIDENCE)))
        assertEquals(4, result.scored)
        assertEquals(1, result.notJudged)
        assertEquals(0.215, result.brier!!, 1e-12)
        val top = result.bins.last()
        assertEquals(3, top.count)
        assertEquals(0.9, top.meanConfidence!!, 1e-12)
        assertEquals(2.0 / 3, top.observedFrequency!!, 1e-12)
        assertNull(result.bins[1].observedFrequency)
    }

    @Test fun missingOutOfRangeAndNonFiniteConfidenceAreCoverageGapsNotScores() {
        val result = AuditCalibration.summarize(listOf(Observation(null, PASS), Observation(Double.NaN, FAIL),
            Observation(1.1, FAIL), Observation(-0.1, PASS), Observation(0.7, NOT_APPLICABLE)))
        assertEquals(0, result.scored)
        assertEquals(4, result.missingConfidence)
        assertEquals(1, result.notJudged)
        assertNull(result.brier)
        assertTrue(result.bins.all { it.count == 0 })
    }
}
