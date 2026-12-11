package org.ecangi.agent.iaaa.spend

import okhttp3.Call
import okhttp3.Connection
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.time.Instant
import java.util.concurrent.TimeUnit

class SpendInterceptorTest {
    private val at = Instant.parse("2026-12-12T12:00:00Z")
    private val body = """{"model":"deepseek-flash","usage":{"prompt_tokens":1000000,"prompt_cache_hit_tokens":800000,"completion_tokens":100000}}"""

    private class Chain(private val json: String) : Interceptor.Chain {
        var sent = 0
        private val req = Request.Builder().url("https://api.deepseek.com/chat/completions").build()
        override fun request() = req
        override fun proceed(request: Request): Response { sent++
            return Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(json.toResponseBody("application/json".toMediaType())).build() }
        override fun connection(): Connection? = null
        override fun call(): Call = throw UnsupportedOperationException()
        override fun connectTimeoutMillis() = 0
        override fun withConnectTimeout(timeout: Int, unit: TimeUnit) = this
        override fun readTimeoutMillis() = 0
        override fun withReadTimeout(timeout: Int, unit: TimeUnit) = this
        override fun writeTimeoutMillis() = 0
        override fun withWriteTimeout(timeout: Int, unit: TimeUnit) = this
    }

    @Test fun everyReplyIsMeteredInDollarsAndNothingIsBlockedWithoutABudget() {
        val recorded = mutableListOf<Long?>()
        val chain = Chain(body)
        SpendInterceptor({ SpendMeter.Status(0, 900_000_000, false, null) }, { _, m -> recorded += m }, { "x" }, { at }).intercept(chain)
        assertEquals(1, chain.sent)
        assertEquals(listOf<Long?>(92_400L), recorded)
    }

    @Test fun aReachedBudgetStopsTheCallBeforeItIsSentAndSaysWhy() {
        val chain = Chain(body)
        try {
            SpendInterceptor({ SpendMeter.Status(0, 20_000_000, false, 20_000_000) }, { _, _ -> }, { "DeepSeek budget reached" }, { at })
                .intercept(chain)
            fail("a reached budget must stop the paid call")
        } catch (e: SpendMeter.BudgetReached) {
            assertEquals("DeepSeek budget reached", e.text)
            assertTrue(e is org.ecangi.agent.iaaa.ProviderFailure.Unavailable)
        }
        assertEquals(0, chain.sent)
    }

    @Test fun aBudgetStopIsNeverRetriedNorSentToTheFallbackProvider() {
        val stop = SpendMeter.BudgetReached(SpendMeter.DEEPSEEK, "x")
        assertTrue(!org.ecangi.agent.iaaa.GeminiFallbackProvider.fallsBack(stop))
        assertTrue(org.ecangi.agent.iaaa.ProviderErrors.isCredential(stop))
    }

    @Test fun anUnknownModelIsRecordedAsUnavailable() {
        val recorded = mutableListOf<Long?>()
        SpendInterceptor({ SpendMeter.Status(0, 0, false, null) }, { _, m -> recorded += m }, { "x" }, { at })
            .intercept(Chain(body.replace("deepseek-flash", "mystery")))
        assertEquals(listOf<Long?>(null), recorded)
    }

    @Test fun aReplyWithoutUsageIsRecordedAsUnavailableNotZero() {   // GPT SPM-04
        val recorded = mutableListOf<Long?>()
        SpendInterceptor({ SpendMeter.Status(0, 0, false, null) }, { _, m -> recorded += m }, { "x" }, { at })
            .intercept(Chain("""{"model":"deepseek-flash","choices":[]}"""))
        assertEquals(listOf<Long?>(null), recorded)
    }
}
