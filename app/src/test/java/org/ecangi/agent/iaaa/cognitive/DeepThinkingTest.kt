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
        assertEquals("unavailable", JSONObject(DeepThinking.Tool().execute(JSONObject().put("reason", "x"))).getString(
            "mode"))
    }

    @Test fun decorationTurnsThinkingOnAndPatchesOnlyToolCallTurns() {
        val body = JSONObject().put("messages", org.json.JSONArray()
            .put(JSONObject().put("role", "assistant").put("content", "hi"))
            .put(JSONObject().put("role", "assistant").put("tool_calls", org.json.JSONArray()))
            .put(JSONObject().put("role", "assistant").put("tool_calls", org.json.JSONArray()).put("reasoning_content",
                "kept")))
        DeepThinking.decorate(body)
        assertEquals("enabled", body.getJSONObject("thinking").getString("type"))
        assertEquals(DeepThinking.MAX_TOKENS, body.getInt("max_tokens"))
        val m = body.getJSONArray("messages")
        assertFalse(m.getJSONObject(0).has("reasoning_content"))
        assertEquals("", m.getJSONObject(1).getString("reasoning_content"))
        assertEquals("kept", m.getJSONObject(2).getString("reasoning_content"))
    }

    /** Owner's test, Dec 11 2026: depth drifted to an earlier topic (his brother) instead of his question. */
    @Test fun theMethodKeepsDepthOnHisLastQuestionAndKnowsItIsPersonal() {
        assertTrue(DeepThinking.METHOD.contains("Answer the question in his LAST message"))
        assertTrue(DeepThinking.METHOD.contains("never bring in unrelated memories or old reports"))
        assertTrue(DeepThinking.METHOD.contains("he is your only user"))
        assertTrue(DeepThinking.METHOD.contains("never describe your own process"))
    }

    /** Brain layer 3: the model asks for research depth; no word list decides it. */
    @Test fun researchDepthAddsTheMultiSourceMethod() = runBlocking {
        val out = withContext(DeepThinking()) {
            DeepThinking.Tool().execute(JSONObject().put("reason", "market study").put("research", true)) }
        val method = JSONObject(out).getString("method")
        assertTrue(method.contains("evidence AGAINST the obvious answer"))
        assertTrue(method.contains("where they contradict each other"))
        val plain = withContext(DeepThinking()) { DeepThinking.Tool().execute(JSONObject().put("reason", "plan")) }
        assertFalse(JSONObject(plain).getString("method").contains("Deep research"))
    }
}
