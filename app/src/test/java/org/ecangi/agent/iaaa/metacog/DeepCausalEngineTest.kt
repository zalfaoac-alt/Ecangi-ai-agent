package org.ecangi.agent.iaaa.metacog

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DeepCausalEngineTest {
    private val form = """{"variables":["X","Y"],"arrows":[["X","Y"]],"hidden":[],
        "probabilities":[{"event":{"Y":1},"given":{"X":0},"p":0.1},
        {"event":{"Y":1},"given":{"X":1},"p":0.9}],
        "query":{"kind":"ATE","cause":"X","outcome":"Y","comparison":"GT","threshold":0}}"""

    @Test fun readOnceAndDeepAgreementIsNotVerification() = runBlocking {
        var reads = 0
        var deep = 0
        val engine = DeepCausalEngine(CausalReader { reads++; form }, DeepPath { deep++; "yes" })
        val result = engine.solve("question")
        assertEquals(Verdict.AGREED, result.verdict)
        assertEquals("yes", result.answer)
        assertEquals(1, reads)
        assertEquals(1, deep)
    }

    @Test fun disagreementGetsExactlyOneMoreDeepPathAndIsVisible() = runBlocking {
        var calls = 0
        val engine = DeepCausalEngine(CausalReader { form }, DeepPath { calls++; "no" })
        val result = engine.solve("question")
        assertEquals("no", result.answer)
        assertEquals(Verdict.AGREED, result.verdict)
        assertEquals(2, calls)
        assertTrue(result.disagreement)
    }

    @Test fun stopAfterDeepDoesNotPublishLateAnswer() = runBlocking {
        var stopped = false
        var calls = 0
        val engine = DeepCausalEngine(CausalReader { form },
            DeepPath { calls++; stopped = true; "yes" }, stopped = { stopped })
        val result = engine.solve("question")
        assertEquals(Verdict.STOPPED, result.verdict)
        assertEquals(null, result.answer)
        assertEquals(1, calls)
    }

    @Test fun malformedFormDoesNotBecomeVerifiedByDeepAnswer() = runBlocking {
        val result = DeepCausalEngine(CausalReader { "incomplete" }, DeepPath { "yes" }).solve("question")
        assertEquals(Verdict.NEEDS_EVIDENCE, result.verdict)
        assertEquals("yes", result.answer)
    }
    @Test fun allStakesAndAvailableModelCountsHaveReachableAgreementOrExplicitReason() = runBlocking {
        for (stakes in Stakes.entries) for (count in 0..8) {
            var calls = 0
            val plan = DeepCausalPlan(stakes, count)
            val result = DeepCausalEngine(CausalReader { calls++; form }, DeepPath { calls++; "yes" })
                .solve("question", plan)
            if (count == 0) {
                assertEquals(Verdict.NO_ANSWER, result.verdict)
                assertEquals(0, calls)
                assertTrue(plan.noAgreementReason != null)
            } else {
                assertEquals(Verdict.AGREED, result.verdict)
                assertEquals(2, calls)
                assertEquals(null, plan.noAgreementReason)
            }
            assertEquals(stakes == Stakes.HIGH, plan.requiresIndependentReview)
        }
    }
}
