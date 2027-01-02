package org.ecangi.agent.iaaa.cognitionruntime

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.metacog.ModelCausalReader
import org.ecangi.agent.iaaa.metacog.ModelDeepPath
import org.ecangi.agent.iaaa.metacog.ModelPaths
import org.ecangi.agent.iaaa.metacog.ReasonContext
import org.ecangi.agent.iaaa.metacog.Strategy
import org.ecangi.agent.iaaa.deepmemory.DeepMemory
import org.ecangi.agent.iaaa.governance.OutboundPolicy
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReasonContextTest {
    private class Capture : LLMProvider {
        val calls = mutableListOf<JSONArray>()
        override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
            assertEquals(0, tools.length())
            assertEquals("none", toolChoice)
            calls += JSONArray(messages.toString())
            return ModelTurn("""{"answer":"synthetic","assumptions":[]}""", finishReason = "stop")
        }
    }

    @Test fun sameFollowUpDifferentOwnerFactsReachesIndependentPathsWithDifferentContext() = runBlocking {
        for (question in listOf("How much remains after spending 60?", "كم بقي بعد صرف 60؟",
            "Combien reste-t-il après 60 ?")) {
            val a = Capture(); val b = Capture()
            val one = ReasonContext.capture(listOf("Approved budget 240 USD"), emptyList())
            val two = ReasonContext.capture(listOf("Approved budget 300 USD"), emptyList())
            ModelPaths(a, question, "test", one).run(Strategy.FORMAL, 0)
            ModelPaths(b, question, "test", two).run(Strategy.FORMAL, 0)
            assertNotEquals(a.calls.single().toString(), b.calls.single().toString())
            assertTrue(a.calls.single().toString().contains("240 USD"))
            assertTrue(b.calls.single().toString().contains("300 USD"))
            assertEquals(question, a.calls.single().getJSONObject(2).getString("content"))
        }
    }

    @Test fun causalFormAndIndependentDeepPathReceiveTheSameSnapshotNotPreviousAnswers() = runBlocking {
        val p = Capture()
        val snapshot = ReasonContext.capture(listOf("Prior table: A 12 B 4"), listOf("Current confirmed fact 8"))
        val q = "Is the effect positive?"
        ModelCausalReader(p, snapshot).read(q)
        ModelDeepPath(p, "same-family", snapshot).answer(q)
        assertEquals(2, p.calls.size)
        assertEquals(p.calls[0].getJSONObject(1).toString(), p.calls[1].getJSONObject(1).toString())
        assertTrue(p.calls[0].toString().contains("Prior table"))
        assertFalse(p.calls[1].toString().contains("synthetic"))
    }

    @Test fun contextNeverGoesToFallbackProviderAndSecretRowsAreNotSent() = runBlocking {
        val snapshot = ReasonContext.capture(listOf("Approved budget 240 USD", "password: dummy12345"),
            listOf("Current fact 42", "email test@example.invalid"))
        val p = Capture()
        ModelPaths(p, "Calculate remainder", "test", snapshot).run(Strategy.FORMAL, 0)
        val original = p.calls.single()
        assertTrue(original.getJSONObject(1).getString("content").contains(DeepMemory.MARKER))
        assertTrue(original.toString().contains("240 USD"))
        assertFalse(original.toString().contains("dummy12345"))
        assertFalse(original.toString().contains("test@example.invalid"))
        val fallback = OutboundPolicy.forFallback(original).toString()
        assertFalse(fallback.contains("240 USD")); assertFalse(fallback.contains("Current fact 42"))
        assertTrue(fallback.contains("Calculate remainder"))
    }

    @Test fun boundedContextNeverCutsAnIndividualFactAndReportsOmission() {
        val oversized = "x".repeat(10_000)
        val snapshot = ReasonContext.capture(listOf(oversized, "latest owner fact 240"), emptyList())
        val p = Capture()
        val messages = ModelPaths(p, "Question", "test", snapshot).messages(Strategy.FORMAL).toString()
        assertFalse(messages.contains("x".repeat(100)))
        assertTrue(messages.contains("latest owner fact 240"))
        assertTrue(messages.contains("omitted"))
    }

    @Test fun withheldAttachmentsNeverLookLikeCompleteEmptyContext() {
        val context = ReasonContext.capture(emptyList(), emptyList(), omittedInput = true)
        val p = Capture()
        val messages = ModelPaths(p, "Read the earlier evidence", "test", context).messages(Strategy.FORMAL)
        assertEquals(3, messages.length())
        assertTrue(messages.getJSONObject(1).getString("content").contains("\"omitted\":true"))
    }

    @Test fun standaloneQuestionRetainsTheExistingTwoMessageContract() {
        val p = Capture()
        val messages = ModelPaths(p, "125 * 16", "test").messages(Strategy.FORMAL)
        assertEquals(2, messages.length())
        assertEquals("125 * 16", messages.getJSONObject(1).getString("content"))
    }
}
