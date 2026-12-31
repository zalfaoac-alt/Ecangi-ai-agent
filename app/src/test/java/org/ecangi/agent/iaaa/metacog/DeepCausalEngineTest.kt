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

    @Test fun typedFormFromTruncatedOrToolCallingProviderIsNotAdmitted() = runBlocking {
        val exact = form.replace("\"p\":0.1", "\"p\":0.1,\"radius\":0").replace("\"p\":0.9", "\"p\":0.9,\"radius\":0")
        fun source(turn: org.ecangi.agent.iaaa.ModelTurn) = object : org.ecangi.agent.iaaa.LLMProvider {
            override suspend fun complete(messages: org.json.JSONArray, tools: org.json.JSONArray,
                toolChoice: String): org.ecangi.agent.iaaa.ModelTurn = turn
        }
        val normal = ModelCausalReader(source(org.ecangi.agent.iaaa.ModelTurn(exact))).read("fixture")
        assertTrue(normal != null)
        assertEquals(null, ModelCausalReader(source(
            org.ecangi.agent.iaaa.ModelTurn(exact, finishReason = "length"))).read("fixture"))
        assertEquals(null, ModelCausalReader(source(org.ecangi.agent.iaaa.ModelTurn(exact,
            listOf(org.ecangi.agent.iaaa.NativeToolCall("x", "unexpected", "{}"))))).read("fixture"))
    }

    /** The engine compares with "yes" and "no" only: an answer in the language of the question would be thrown away. */
    @Test fun theDeepAnswerIsAskedForInEnglishWhateverTheLanguage() = runBlocking {
        var system = ""
        val provider = object : org.ecangi.agent.iaaa.LLMProvider {
            override suspend fun complete(messages: org.json.JSONArray, tools: org.json.JSONArray,
                toolChoice: String): org.ecangi.agent.iaaa.ModelTurn {
                system = messages.getJSONObject(0).getString("content")
                return org.ecangi.agent.iaaa.ModelTurn("{\"answer\":\"yes\",\"assumptions\":[]}")
            }
        }
        assertEquals("yes", ModelDeepPath(provider, "f").answer("هل يسبب التدخين السرطان؟"))
        assertTrue(system, system.startsWith(ModelDeepPath.YES_NO) && "exactly the English word yes" in system)
        assertTrue(system, "language of the question unless told otherwise above" in system)
    }
}
