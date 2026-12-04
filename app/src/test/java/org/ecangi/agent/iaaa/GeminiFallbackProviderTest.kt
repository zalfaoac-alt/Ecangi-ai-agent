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
    private fun geminiCandidate(reason: String) = """{"candidates":[{"finishReason":"$reason","content":{"parts":[{"text":"⚠️ رد احتياطي"}]}}]}"""
    private val geminiOk: suspend (String) -> String = { geminiCandidate("STOP") }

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

    @Test fun geminiTokenLimitIsNotReportedAsCompletedAndExposesNoPartialContent() = runBlocking {
        for (reason in listOf("MAX_TOKENS", "CONTINUATION")) {
            val p = GeminiFallbackProvider(failing(IOException("DeepSeek HTTP 402")), { geminiCandidate(reason) }) { true }
            val result = p.complete(msgs, JSONArray(), "auto")
            assertEquals("length", result.finishReason)
            assertNull(result.content)
        }
    }

    @Test fun blockedOrUnfinishedGeminiCandidatesKeepTheOriginalFailure() = runBlocking {
        for (reason in listOf("SAFETY", "", "MALFORMED_RESPONSE")) {
            val original = IOException("DeepSeek HTTP 402")
            val p = GeminiFallbackProvider(failing(original), { geminiCandidate(reason) }) { true }
            assertSame(original, runCatching { p.complete(msgs, JSONArray(), "auto") }.exceptionOrNull())
        }
    }

    @Test fun eaglesOwnBadRequestsDoNotFallBack() {
        assertFalse(GeminiFallbackProvider.fallsBack(IOException("DeepSeek HTTP 400: bad")))
        assertFalse(GeminiFallbackProvider.fallsBack(java.net.UnknownHostException("api.deepseek.com")))
        assertFalse(GeminiFallbackProvider.fallsBack(IOException("DeepSeek HTTP 503"), transientSoFar = 1))
        assertTrue(GeminiFallbackProvider.fallsBack(IOException("DeepSeek HTTP 503"), transientSoFar = 3))
    }

    @Test fun requiredToolsAndCredentialsNeverTriggerCrossProviderFallback() = runBlocking {
        for ((failure, choice) in listOf(
            ProviderErrors.Http(ProviderErrors.Vendor.DEEPSEEK, 402) to "required",
            ProviderErrors.Http(ProviderErrors.Vendor.DEEPSEEK, 401) to "auto",
            ProviderErrors.Http(ProviderErrors.Vendor.DEEPSEEK, 403) to "auto",
            DeepSeekKeyMissing() to "auto"
        )) {
            var sent = 0
            val p = GeminiFallbackProvider(failing(failure), { sent++; geminiCandidate("STOP") }) { true }
            assertSame(failure, runCatching { p.complete(msgs, JSONArray(), choice) }.exceptionOrNull())
            assertEquals(0, sent)
        }
    }

    @Test fun independentFailuresDoNotAccumulateToTriggerFallback() = runBlocking {
        var sent = 0
        val failure = ProviderErrors.Http(ProviderErrors.Vendor.DEEPSEEK, 503)
        val p = GeminiFallbackProvider(failing(failure), { sent++; geminiCandidate("STOP") }) { true }
        repeat(5) { assertSame(failure, runCatching { p.complete(msgs, JSONArray(), "auto") }.exceptionOrNull()) }
        assertEquals(0, sent)
        val complete = ModelTransportRetry.complete(p, msgs, JSONArray(), "auto", List(3) { 0L })
        assertEquals("stop", complete.finishReason)
        assertEquals(1, sent)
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
