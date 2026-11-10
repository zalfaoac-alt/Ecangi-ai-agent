package org.ecangi.agent

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ProviderRoutingPolicyTest {
    @Test fun imageAndVideoNeverFallbackToTextProvider() {
        val image = JSONArray().put(JSONObject().put("content", "analyze [IGNACIO_IMAGE_JPEG_BASE64]AAA="))
        val video = JSONArray().put(JSONObject().put("content", "analyze [IGNACIO_VIDEO_1]"))
        assertEquals(listOf("gemini"), ProviderRoutingPolicy.order(image))
        assertEquals(listOf("gemini"), ProviderRoutingPolicy.order(video))
    }
    @Test fun textFallbackOrderIsDeterministic() {
        assertEquals(listOf("groq", "deepseek", "openrouter", "gemini", "cloudflare"), ProviderRoutingPolicy.order(JSONArray()))
    }
    @Test fun malformedOrUnexpectedResponseIsRejected() {
        assertFalse(ProviderRoutingPolicy.isAgentResponseValid("not json"))
        assertFalse(ProviderRoutingPolicy.isAgentResponseValid("{}"))
        assertFalse(ProviderRoutingPolicy.isAgentResponseValid("{\"type\":\"final\"}"))
        assertFalse(ProviderRoutingPolicy.isAgentResponseValid("{\"type\":\"tool\",\"tool\":\"clock\"}"))
        assertTrue(ProviderRoutingPolicy.isAgentResponseValid("{\"type\":\"final\",\"answer\":\"ok\"}"))
        assertTrue(ProviderRoutingPolicy.isAgentResponseValid("{\"type\":\"tool\",\"tool\":\"clock\",\"arguments\":{}}"))
    }
}
