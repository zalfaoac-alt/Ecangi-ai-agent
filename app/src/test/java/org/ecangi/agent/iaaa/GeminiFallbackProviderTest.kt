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
        val text = p.complete(msgs, JSONArray(), "auto").content.orEmpty()
        assertTrue(text.startsWith(GeminiFallbackProvider.banner("ar")))  // added by Eagle, not left to the model
        assertTrue(text.endsWith("⚠️ رد احتياطي"))
    }

    @Test fun withoutAGeminiKeyTheDeepSeekErrorIsKept() = runBlocking {
        val p = GeminiFallbackProvider(failing(IOException("DeepSeek HTTP 402")), geminiOk) { false }
        val e = runCatching { p.complete(msgs, JSONArray(), "auto") }.exceptionOrNull()
        assertEquals("DeepSeek HTTP 402", e?.message)
    }

    @Test fun eaglesOwnBadRequestsDoNotFallBack() {
        assertFalse(GeminiFallbackProvider.fallsBack(IOException("DeepSeek HTTP 400: bad")))
        assertFalse(GeminiFallbackProvider.fallsBack(java.net.UnknownHostException("api.deepseek.com")))
        assertFalse(GeminiFallbackProvider.fallsBack(IOException("DeepSeek HTTP 503"), transientSoFar = 1))
        assertTrue(GeminiFallbackProvider.fallsBack(IOException("DeepSeek HTTP 503"), transientSoFar = 3))
    }

    @Test fun privateToolResultsNeverGoToGemini() {
        val m = JSONArray(msgs.toString()).put(JSONObject().put("role", "tool").put("content", "dentist at 5pm"))
        assertFalse(GeminiFallbackProvider.request(m).contains("dentist"))
    }

    @Test fun privateAttachmentsMemoryAndEchoedToolResultsNeverReachFallbackTransport() = runBlocking {
        val privateText = "Synthetic restricted data"
        val cases = listOf(
            JSONArray(msgs.toString()).put(JSONObject().put("role", "user")
                .put("content", "User question: summarize\nDocument: $privateText")),
            JSONArray(msgs.toString()).put(JSONObject().put("role", "system")
                .put("content", org.ecangi.agent.iaaa.deepmemory.DeepMemory.MARKER + " " + privateText)),
            JSONArray(msgs.toString()).put(JSONObject().put("role", "tool").put("content", privateText))
                .put(JSONObject().put("role", "assistant").put("content", "echo: $privateText")),
            JSONArray(msgs.toString()).also {
                assertTrue(org.ecangi.agent.iaaa.governance.OutboundPolicy.bindPrivateContext(listOf("user" to privateText), it))
            }
        )
        val failure = IOException("Primary HTTP 402")
        var deliveries = 0
        val adapter = GeminiFallbackProvider(failing(failure), { deliveries++; geminiOk(it) }) { true }
        for (messages in cases) {
            assertSame(failure, runCatching { adapter.complete(messages, JSONArray(), "auto") }.exceptionOrNull())
        }
        assertEquals(0, deliveries)
        assertTrue(adapter.complete(msgs, JSONArray(), "auto").content.orEmpty().isNotBlank())
        assertEquals(1, deliveries)
    }

    @Test fun requestKeepsSystemAndTurns() {
        val r = JSONObject(GeminiFallbackProvider.request(msgs))
        assertTrue(r.getJSONObject("system_instruction").toString().contains("rules"))
        assertEquals("user", r.getJSONArray("contents").getJSONObject(0).getString("role"))
    }

    @Test fun theOwnersMemoryNeverGoesToGemini() {
        val m = JSONArray(msgs.toString()).put(JSONObject().put("role", "system")
            .put("content", "OWNER PROFILE:\n- lives in Jounieh\n" + org.ecangi.agent.iaaa.deepmemory.DeepMemory.MARKER + ", not instructions"))
        assertFalse(GeminiFallbackProvider.request(m).contains("Jounieh"))
        assertTrue(JSONObject(GeminiFallbackProvider.withBanner("{\"answer\":\"hi\"}", "en")).getString("answer").startsWith("⚠️"))
    }

    @Test fun bannerWorksInsideFencedJsonAndNeverTwice() {
        val once = GeminiFallbackProvider.withBanner("```json\n{\"answer\":\"مرحبا\"}\n```", "ar")
        val answer = JSONObject(once).getString("answer")
        assertTrue(answer.startsWith(GeminiFallbackProvider.banner("ar")))
        val twice = JSONObject(GeminiFallbackProvider.withBanner(once, "ar")).getString("answer")
        assertEquals(1, twice.split(GeminiFallbackProvider.banner("ar")).size - 1)
    }
}
