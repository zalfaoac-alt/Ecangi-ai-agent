package org.ecangi.agent.iaaa

import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class GeminiFallbackProviderTest {
    private val msgs = JSONArray().put(JSONObject().put("role", "system").put("content", "rules"))
        .put(JSONObject().put("role", "user").put("content", "مرحبا"))
    private fun failing(e: Throwable) = object : LLMProvider {
        override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn = throw e
    }
    private val geminiOk: suspend (String) -> String = { """{"candidates":[{"content":{"parts":[{"text":"⚠️ رد احتياطي"}]}}]}""" }

    @Test fun anEmptyBalanceFallsBackToGemini() = runBlocking {
        val p = GeminiFallbackProvider(failing(IOException("DeepSeek HTTP 402: Insufficient Balance")), geminiOk) { true }
        assertEquals("⚠️ رد احتياطي", p.complete(msgs, JSONArray(), "auto").content)
    }

    @Test fun withoutAGeminiKeyTheDeepSeekErrorIsKept() = runBlocking {
        val p = GeminiFallbackProvider(failing(IOException("DeepSeek HTTP 402")), geminiOk) { false }
        val e = runCatching { p.complete(msgs, JSONArray(), "auto") }.exceptionOrNull()
        assertEquals("DeepSeek HTTP 402", e?.message)
    }

    @Test fun eaglesOwnBadRequestsDoNotFallBack() {
        assertFalse(GeminiFallbackProvider.fallsBack(IOException("DeepSeek HTTP 400: bad")))
        assertTrue(GeminiFallbackProvider.fallsBack(java.net.UnknownHostException("api.deepseek.com")))
    }

    @Test fun requestKeepsSystemAndTurns() {
        val r = JSONObject(GeminiFallbackProvider.request(msgs))
        assertTrue(r.getJSONObject("system_instruction").toString().contains("rules"))
        assertEquals("user", r.getJSONArray("contents").getJSONObject(0).getString("role"))
    }
}
