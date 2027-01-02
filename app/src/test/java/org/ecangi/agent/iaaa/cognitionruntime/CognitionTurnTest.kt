package org.ecangi.agent.iaaa.cognitionruntime

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.creative.*
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CognitionTurnTest {
    private val provider = object : LLMProvider {
        override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String) = ModelTurn("ok")
    }

    @Test fun sameStageCannotRunTwiceAndReceiptsNeverCrossTurns() {
        val a = CognitionTurn(provider, "A") { true }
        val b = CognitionTurn(provider, "B") { true }
        assertTrue(a.claim("reason"))
        assertFalse(a.claim("reason"))
        assertTrue(b.claim("reason"))
        a.recordReason(org.ecangi.agent.iaaa.metacog.Verdict.DISPUTED)
        assertNull(b.verdict)
        assertTrue(b.hypotheses().isEmpty())
    }

    @Test fun oldTurnCannotClaimAfterItsOriginalPermitWasRevoked() {
        var alive = true
        val session = CognitionTurn(provider, "A") { alive }
        assertTrue(session.claim("reason"))
        alive = false
        assertFalse(session.claim("discovery"))
    }

    @Test fun cognitiveProviderNeverDispatchesToolsOrFourthCall() = runBlocking {
        var calls = 0
        val delegate = object : LLMProvider {
            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
                calls++
                assertEquals(0, tools.length())
                assertEquals("none", toolChoice)
                return ModelTurn("ok")
            }
        }
        val bound = CognitiveProvider(delegate, { true })
        repeat(3) { bound.complete(JSONArray(), JSONArray(), "none") }
        assertTrue(runCatching { bound.complete(JSONArray(), JSONArray(), "none") }.isFailure)
        assertTrue(runCatching { bound.complete(JSONArray(), JSONArray().put("outside"), "auto") }.isFailure)
        assertEquals(3, calls)
    }

    @Test fun replyAfterRevocationIsDiscarded() = runBlocking {
        var allowed = true
        val p = CognitiveProvider(object : LLMProvider {
            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
                allowed = false
                return ModelTurn("late")
            }
        }, { allowed })
        assertTrue(runCatching { p.complete(JSONArray(), JSONArray(), "none") }
            .exceptionOrNull() is kotlinx.coroutines.CancellationException)
    }

    @Test fun insightIsBoundToTypedCurrentReceiptAndUnmatchedIdeasRemainUntested() = runBlocking {
        val item = InsightItem("Idea", "mechanism", "reason", emptyList(), "step", "risk",
            PreMortem("cause", "step", "gap"), PriorArt.INSUFFICIENT_SEARCH, ClaimKind.HYPOTHESIS,
            emptyList(), emptyList(), 0, 0)
        val session = CognitionTurn(provider, "owner") { true }
        val outcome = InsightOutcome(Status.COMPLETE, true, null, listOf(item), emptyList(), emptyList(), emptyList(),
            emptyList(), emptyList(), Usage(0, 0, 0, 0), emptyList())
        session.recordInsights(outcome)
        val report = ControlledLab.discover(session.hypotheses(), null) { false }
        assertEquals(1, report.findings.size)
        assertEquals(org.ecangi.agent.iaaa.discovery.Outcome.NOT_TESTED, report.findings.single().outcome)
        assertEquals(0, report.trialsUsed)
        session.recordInsights(outcome.copy(status = Status.STOPPED))
        assertTrue(session.hypotheses().isEmpty())
    }
}
