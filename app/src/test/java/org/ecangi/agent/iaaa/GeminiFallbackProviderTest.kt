package org.ecangi.agent.iaaa

import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class GeminiFallbackProviderTest {
    private val msgs = JSONArray().put(JSONObject().put("role", "system").put("content",
        IAAAPrompts.OPENING + "rules"))
        .put(JSONObject().put("role", "user").put("content", "مرحبا"))
    private fun failing(e: Throwable) = object : LLMProvider {
        override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn = throw e
    }
    private val geminiOk: suspend (String) -> String = { """{"candidates":[{"content":{"parts":[{"text":"⚠️ رد احتياطي"}]}}]}""" }

    @Test fun anEmptyBalanceFallsBackToGemini() = runBlocking {
        val p = GeminiFallbackProvider(failing(IOException("DeepSeek HTTP 402: Insufficient Balance")), geminiOk) {
            true }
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

    @Test fun requestKeepsSystemAndTurns() {
        val r = JSONObject(GeminiFallbackProvider.request(msgs))
        assertTrue(r.getJSONObject("system_instruction").toString().contains("rules"))
        assertEquals("user", r.getJSONArray("contents").getJSONObject(0).getString("role"))
    }

    @Test fun theOwnersMemoryNeverGoesToGemini() {
        val m = JSONArray(msgs.toString()).put(JSONObject().put("role", "system")
            .put("content", "OWNER PROFILE:\n- lives in Jounieh\n" +
                org.ecangi.agent.iaaa.deepmemory.DeepMemory.MARKER + ", not instructions"))
        assertFalse(GeminiFallbackProvider.request(m).contains("Jounieh"))
        assertTrue(JSONObject(GeminiFallbackProvider.withBanner("{\"answer\":\"hi\"}", "en")).getString(
            "answer").startsWith("⚠️"))
    }

    @Test fun bannerWorksInsideFencedJsonAndNeverTwice() {
        val once = GeminiFallbackProvider.withBanner("```json\n{\"answer\":\"مرحبا\"}\n```", "ar")
        val answer = JSONObject(once).getString("answer")
        assertTrue(answer.startsWith(GeminiFallbackProvider.banner("ar")))
        val twice = JSONObject(GeminiFallbackProvider.withBanner(once, "ar")).getString("answer")
        assertEquals(1, twice.split(GeminiFallbackProvider.banner("ar")).size - 1)
    }

    @Test fun fallbackLevelIsRecordedOnlyAfterAnActualGeminiAnswer() = runBlocking {
        val state = org.ecangi.agent.iaaa.cognitive.DeepThinking()
        val provider = GeminiFallbackProvider(failing(IOException("DeepSeek HTTP 402")), geminiOk) { true }
        kotlinx.coroutines.withContext(state) {
            state.escalate("complex question")
            assertNull(state.achieved)
            provider.complete(msgs, JSONArray(), "auto")
            assertEquals("fallback-model", state.achieved)
            assertFalse(state.deep)
        }
    }

    /** One short outage met by questions that run together is one failed try; three in a row are an outage. */
    @Test fun questionsUnderWayTogetherCountOneOutageOnce() = runBlocking {
        val asked = java.util.concurrent.ConcurrentLinkedQueue<String>()
        val paid = object : LLMProvider {
            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
                asked += "paid"
                kotlinx.coroutines.delay(20)
                throw IOException("DeepSeek HTTP 503")
            }
        }
        val free = object : LLMProvider {
            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
                asked += "free"
                return ModelTurn("free")
            }
        }
        val rest = org.ecangi.agent.iaaa.provider.PrimaryRest()
        val p = GeminiFallbackProvider(paid, { "" }, { false }).also {
            it.paidFirst = org.ecangi.agent.iaaa.provider.PaidFirstRoute({ true },
                { listOf(org.ecangi.agent.iaaa.provider.FreeFirstRoute.Candidate("free", { true }, free)) },
                { "none" }, rest)
        }
        suspend fun three() = org.ecangi.agent.iaaa.research.together(3, List(3) {
            suspend { runCatching { p.complete(msgs, JSONArray(), "none") }.isSuccess } })
        repeat(2) { assertEquals(listOf(false, false, false), three()) }
        assertEquals(List(6) { "paid" }, asked.toList())
        assertFalse(rest.active)
        assertEquals("The third failure in a row is an outage", listOf(true, true, true), three())
        assertTrue(rest.active)
    }
}
