package org.ecangi.agent.iaaa.provider

import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.NativeToolCall
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ProviderTurnTest {
    private fun size(text: String) =
        ProviderTurn.tokens(JSONObject().put("t", text)) - ProviderTurn.tokens(JSONObject().put("t", ""))

    @Test fun theSizeIsNeverFarBelowWhatServicesCount() {
        assertEquals("about four letters a token in English, so three is careful", 1000, size("a".repeat(3000)))
        assertEquals("Arabic takes up to one a letter", 1000, size("م".repeat(1000)))
    }

    @Test fun onlyMissingAndRepeatedIdsAreReplaced() {
        val before = JSONArray().put(JSONObject().put("role", "assistant").put("tool_calls",
            JSONArray().put(JSONObject().put("id", "a")))).put(JSONObject().put("role", "user"))
        val turn = ModelTurn(null, listOf("a", "b", "b", "c").map { NativeToolCall(it, "read", "{}") })
        val ids = ProviderTurn.distinct(turn, before).toolCalls.map { it.id }
        assertEquals("b" to "c", ids[1] to ids[3])
        assertTrue(ids[0].startsWith("call_") && ids[2].startsWith("call_"))
        assertEquals(4, ids.toSet().size)
        assertEquals("the order and the calls stay", turn.toolCalls.map { it.name },
            ProviderTurn.distinct(turn, before).toolCalls.map { it.name })
    }
}
