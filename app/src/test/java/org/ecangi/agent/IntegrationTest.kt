package org.ecangi.agent

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** Deterministic integration-contract checks. Network/Room end-to-end remains uncovered. */
class IntegrationTest {
    @Test fun imagePayloadRoutesExclusivelyToGemini() {
        val turns = JSONArray().put(JSONObject().put("role", "user").put("content", "inspect [IGNACIO_IMAGE_JPEG_BASE64]AA=="))
        assertEquals(listOf("gemini"), ProviderRoutingPolicy.order(turns))
    }
    @Test fun textRoutingHasDeterministicFallbackCandidates() {
        val candidates = ProviderRoutingPolicy.order(JSONArray())
        assertEquals("groq", candidates.first())
        assertEquals("deepseek", candidates[1])
        assertEquals(5, candidates.distinct().size)
    }
    @Test fun mockedProviderJsonContractRejectsHttpErrorBody() {
        val mockedHttp500Body = """{"error":{"message":"service unavailable"}}"""
        assertFalse(ProviderRoutingPolicy.isAgentResponseValid(mockedHttp500Body))
        assertTrue(ProviderRoutingPolicy.isAgentResponseValid("""{"type":"final","answer":"رد تجريبي"}"""))
    }
}
