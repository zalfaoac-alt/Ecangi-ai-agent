package org.ecangi.agent.iaaa.research

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.ProviderFailure
import org.ecangi.agent.iaaa.ToolDefinition
import org.ecangi.agent.iaaa.cognitive.DeepThinking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The budget of calls, the end after a refusal, and the fence of deep thinking, with and without company. */
class ResearchCallsTest {
    private var asked = 0
    private fun model(answer: (String) -> String) = object : LLMProvider {
        override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
            asked++
            return ModelTurn(answer(messages.getJSONObject(messages.length() - 1).getString("content")))
        }
    }
    private fun calls(lanes: Int, budget: Int = 48, answer: (String) -> String = { it }) =
        ResearchCalls(model(answer), ResearchRounds.Limits(2, 8000, budget, lanes), null, "scope")
    private val tool = object : NativeTool {
        override val definition = ToolDefinition("web_search", "", JSONObject())
        override suspend fun execute(arguments: JSONObject) = """{"results":[]}"""
    }

    @Test fun noToolCallGoesBeyondTheBudget() = runBlocking {
        val calls = calls(4, budget = 3)
        val got = calls.toolAll(List(5) { tool to JSONObject().put("query", "q$it") })
        assertEquals(listOf(true, true, true, false, false), got.map { it != null })
        assertEquals(listOf("deep:scope:1", "deep:scope:2", "deep:scope:3"), calls.records.map { it.id })
        assertNull(calls.tool(tool, JSONObject()))
        assertEquals(3, calls.toolCalls)
    }

    @Test fun aRefusalEndsTheQuestionsAndAPassingFailureDoesNot() = runBlocking {
        for (lanes in listOf(1, 3)) {
            val calls = calls(lanes) {
                if (it == "no") throw ProviderFailure.Unavailable("budget")
                if (it == "cut") throw java.io.IOException("reset")
                it
            }
            assertEquals(listOf(null, "a"), calls.askAll(listOf("cut", "a")))
            assertNull(calls.providerFailure)
            calls.askAll(listOf("no", "b"))
            assertTrue(calls.refused)
            val before = asked
            assertEquals(listOf<String?>(null), calls.askAll(listOf("c")))
            assertNull(calls.complete(JSONArray()))
            assertEquals("Nothing is asked after a refusal", before, asked)
        }
    }

    @Test fun aFenceAlreadyUpStaysUpInTheFastMode() = runBlocking {
        val route = DeepThinking().apply {
            escalate("x")
            repeat(2) { accepts(ModelTurn(null, finishReason = "length")) }
            takeLastTry()
        }
        withContext(route) {
            assertEquals(listOf<String?>(null), calls(3).askAll(listOf("one more")))
        }
        assertEquals(0, asked)
    }
}
