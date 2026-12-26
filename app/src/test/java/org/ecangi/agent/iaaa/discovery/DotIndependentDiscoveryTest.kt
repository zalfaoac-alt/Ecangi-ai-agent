package org.ecangi.agent.iaaa.discovery

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Independent frozen-head witnesses, prepared without opening the author's tests. */
class DotIndependentDiscoveryTest {
    private val hypothesis = Hypothesis("one", "synthetic comparison", Prediction("score", 0.1))

    @Test fun informativeMissingPairsMustNotBecomePositiveEvidence() = runBlocking {
        var attempted = 0
        // Underlying paired gains alternate +1/-1; true mean zero. Negative outcomes fail to return.
        val biased = Experiment {
            attempted++
            if (attempted % 2 == 1) Trial(1.0, 0.0) else null
        }
        val result = DiscoveryEngine(DiscoveryPlan(1000)).run(mapOf(hypothesis to biased), 72L).findings.single()
        assertTrue(result.failedTrials > 0)
        assertFalse("Missing losing pairs gave a false finding: $result", result.outcome == Outcome.SUPPORTED)
    }

    @Test fun stopInsideDecisiveTrialMustNotPublishNewSupport() = runBlocking {
        val positive = Experiment { Trial(1.0, 0.0) }
        val reference = DiscoveryEngine(DiscoveryPlan(1000)).run(mapOf(hypothesis to positive), 71L)
        assertEquals(Outcome.SUPPORTED, reference.findings.single().outcome)
        val decisive = reference.trialsUsed
        var calls = 0
        var stopped = false
        val experiment = Experiment {
            calls++
            if (calls == decisive) stopped = true
            Trial(1.0, 0.0)
        }
        val result = DiscoveryEngine(DiscoveryPlan(1000)) { stopped }.run(mapOf(hypothesis to experiment), 71L)
        assertTrue(result.stopped)
        assertFalse("Late result after Stop crossed support", result.findings.single().outcome == Outcome.SUPPORTED)
    }

    @Test fun finiteExtremeValuesCannotConfirmRelationToConstantColumn() {
        val columns = mapOf("extreme" to List(20) { if (it % 2 == 0) 1e308 else -1e308 },
            "constant" to List(20) { 0.0 })
        val result = try { PatternFinder().find(columns, 9L) } catch (_: IllegalArgumentException) { return }
        assertTrue("Constant column cannot carry a relation: ${result.confirmed}", result.confirmed.isEmpty())
    }

    @Test fun lowerBoundNeverExceedsExactConstantGain() = runBlocking {
        val exact = 0.15
        val experiment = Experiment { Trial(0.5 + exact, 0.5) }
        val report = DiscoveryEngine(DiscoveryPlan(2000)).run(mapOf(hypothesis to experiment), 42L)
        val finding = report.findings.single()
        assertEquals(Outcome.SUPPORTED, finding.outcome)
        assertTrue(requireNotNull(finding.atLeast) <= exact + 1e-12)
    }

    @Test fun tiesAndConstantColumnsDoNotCreateDiscovery() {
        val columns = mapOf("a" to List(20) { 3.0 }, "b" to List(20) { 4.0 })
        val report = PatternFinder().find(columns, 11L)
        assertEquals(1, report.pairsLookedAt)
        assertTrue(report.confirmed.isEmpty())
    }
}
