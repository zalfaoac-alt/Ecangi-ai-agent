package org.ecangi.agent.iaaa.cognitive

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeepThinkingTest {
    @Test fun theModelSwitchesOnlyItsOwnRequestToDepth() = runBlocking {
        val state = DeepThinking()
        assertFalse(state.deep)
        val out = withContext(state) { DeepThinking.Tool().execute(JSONObject().put("reason", "compare offers")) }
        assertTrue(state.deep)
        assertEquals("compare offers", state.reason)
        assertEquals("deep", JSONObject(out).getString("mode"))
        assertTrue(JSONObject(out).getString("method").contains("what he really needs"))
        // Another request (another state) is untouched.
        assertFalse(DeepThinking().deep)
    }

    @Test fun withoutARequestStateTheToolSaysSoAndChangesNothing() = runBlocking {
        assertEquals("unavailable", JSONObject(DeepThinking.Tool().execute(JSONObject().put("reason", "x"))).getString("mode"))
    }

    @Test fun decorationTurnsThinkingOnAndPatchesOnlyToolCallTurns() {
        val body = JSONObject().put("messages", org.json.JSONArray()
            .put(JSONObject().put("role", "assistant").put("content", "hi"))
            .put(JSONObject().put("role", "assistant").put("tool_calls", org.json.JSONArray()))
            .put(JSONObject().put("role", "assistant").put("tool_calls", org.json.JSONArray()).put("reasoning_content", "kept")))
        DeepThinking.decorate(body)
        assertEquals("enabled", body.getJSONObject("thinking").getString("type"))
        assertEquals(DeepThinking.MAX_TOKENS, body.getInt("max_tokens"))
        val m = body.getJSONArray("messages")
        assertFalse(m.getJSONObject(0).has("reasoning_content"))
        assertEquals("", m.getJSONObject(1).getString("reasoning_content"))
        assertEquals("kept", m.getJSONObject(2).getString("reasoning_content"))
    }
}
