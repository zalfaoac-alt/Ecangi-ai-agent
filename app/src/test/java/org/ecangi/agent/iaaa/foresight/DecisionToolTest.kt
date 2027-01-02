package org.ecangi.agent.iaaa.foresight

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelTurn
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DecisionToolTest {
    private val asked = java.util.Collections.synchronizedList(mutableListOf<String>())
    private fun run(arguments: String, reply: (String) -> String) = runBlocking {
        JSONObject(DecisionTool { object : LLMProvider {
            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
                asked += messages.toString(); return ModelTurn(reply(messages.toString()))
            }
        } }.execute(JSONObject(arguments)))
    }
    private val offer = """{"decision":"take the job?","options":["take it","stay"],"facts":"F"}"""

    @Test fun everyOptionHasAnAdvocateAndAnOpponentWhoDoNotSeeEachOther() {
        val out = run(offer) { if ("You argue for" in it) """{"argument":"pro"}""" else """{"argument":"contra"}""" }.getJSONArray("options")
        assertEquals(4, asked.toSet().size)
        assertEquals(listOf("take it", "stay"), (0..1).map { out.getJSONObject(it).getString("option") })
        assertEquals("contra", out.getJSONObject(1).getJSONObject("strongest_case_against").getString("argument"))
        assertTrue(asked.none { "contra" in it })
    }

    @Test fun aServiceThatDoesNotAnswerIsSaidAndOneOptionIsNoDecision() {
        assertTrue(run(offer) { "no" }.toString().contains("UNAVAILABLE"))
        assertTrue(run("""{"decision":"d","options":["a","a"],"facts":""}""") { "no" }.toString().contains("INVALID_ARGUMENT"))
    }

    /** Dot D6-06. */
    @Test fun aCaseThatDidNotComeBackIsCounted() {
        val out = run(offer) { if ("You argue for" in it) """{"argument":"pro"}""" else "no" }
        assertTrue(out.getString("missing").startsWith("2 of 4"))
        assertFalse(run(offer) { """{"argument":"x"}""" }.has("missing"))
    }
}
