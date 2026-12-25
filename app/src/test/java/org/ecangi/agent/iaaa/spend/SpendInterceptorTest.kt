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
import org.ecangi.agent.iaaa.selfcheck.AuditPaidCalls
import org.ecangi.agent.iaaa.selfcheck.AuditRunPolicy
import org.ecangi.agent.iaaa.selfcheck.AuditSpendLedger
import java.time.Instant
import java.util.concurrent.TimeUnit

class SpendInterceptorTest {
    private val at = Instant.parse("2026-12-12T12:00:00Z")
    private val body = """{"model":"deepseek-flash","usage":{"prompt_tokens":1000000,"prompt_cache_hit_tokens":800000,"completion_tokens":100000}}"""

    private class Chain(private val json: String, audit: AuditPaidCalls? = null) : Interceptor.Chain {
        var sent = 0
        private val req = Request.Builder().url("https://api.deepseek.com/chat/completions")
            .tag(AuditPaidCalls::class.java, audit).build()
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
    @Test fun taggedRequestsMustFitTheWholeRunAndUnknownUsageStopsTheNextDispatch() {
        val directory = java.nio.file.Files.createTempDirectory("eagle-audit-interceptor").toFile()
        try {
            val ledger = AuditSpendLedger(directory.resolve("budget"))
            val cost = SpendMeter.DEEPSEEK
            val plan = listOf(AuditPaidCalls.Allowance(cost, 100_000L), AuditPaidCalls.Allowance(cost, 100_000L), AuditPaidCalls.Allowance(cost, 100_000L))
            val estimate = AuditRunPolicy.Estimate(mapOf(cost to 300_000L),
                3, SpendMeter.PRICE_TABLE_VERSION)
            val run = AuditPaidCalls.open(ledger, plan, estimate, estimate)
            val interceptor = SpendInterceptor({ SpendMeter.Status(0, 0, false, null) }, { _, _ -> }, { "x" }, { at })
            val known = Chain(body, run)
            interceptor.intercept(known).close()
            assertEquals(1, known.sent)
            val missing = Chain("""{"model":"deepseek-flash","choices":[]}""", run)
            interceptor.intercept(missing).close()
            assertEquals(1, missing.sent)
            val blocked = Chain(body, run)
            val refusal = runCatching { interceptor.intercept(blocked) }.exceptionOrNull()
            assertTrue(refusal is SpendMeter.BudgetReached)
            assertEquals(0, blocked.sent)
            run.finish()
            assertEquals(mapOf(cost to 92_400L), ledger.snapshot().byProvider)
            assertTrue(ledger.snapshot().unknownCost)
            assertTrue(runCatching { AuditPaidCalls.open(ledger, plan, estimate, estimate) }.exceptionOrNull() is SpendMeter.BudgetReached)
        } finally { directory.deleteRecursively() }
    }

    @Test fun mismatchedReviewedEstimateCannotReserveOrSend() {
        val directory = java.nio.file.Files.createTempDirectory("eagle-audit-estimate").toFile()
        try {
            val ledger = AuditSpendLedger(directory.resolve("budget"))
            val plan = listOf(AuditPaidCalls.Allowance(SpendMeter.DEEPSEEK, 20))
            val estimate = AuditRunPolicy.Estimate(mapOf(SpendMeter.DEEPSEEK to 19L), 1, SpendMeter.PRICE_TABLE_VERSION)
            val refusal = runCatching {
                AuditPaidCalls.open(ledger, plan, estimate, estimate)
            }.exceptionOrNull()
            assertTrue(refusal is SpendMeter.BudgetReached)
            assertEquals(0L, ledger.snapshot().heldMicros)
        } finally { directory.deleteRecursively() }
    }

    private fun answered(code: Int, json: String = "") = { request: Request -> Response.Builder().request(request)
        .protocol(Protocol.HTTP_1_1).code(code).message("synthetic")
        .body(json.toResponseBody("application/json".toMediaType())).build() }

    private fun broken(e: java.io.IOException) = { _: Request -> throw e }

    private class Wire(private val answer: (Request) -> Response) {
        var sent = 0
        val costs = mutableListOf<Long?>()
        val bounds = mutableListOf<Long?>()
        var status = SpendMeter.Status(0, 0, false, null)
        val meter = SpendInterceptor({ status }, { _, m -> costs += m }, { "budget" },
            unknown = { _, m -> bounds += m })
        private val client = okhttp3.OkHttpClient.Builder().addInterceptor(meter)
            .addInterceptor { sent++; answer(it.request()) }.build()
        fun send() = runCatching { client.newCall(Request.Builder().url("https://api.deepseek.com/v1")
            .tag(SpendBound::class.java, SpendBound(700)).build()).execute().close() }
    }

    /** Dot's cases of 25 December 2026. */
    @Test fun aBudgetCannotBeKeptOverACostNobodyCanBound() {
        val wire = Wire(answered(200, body))
        wire.status = SpendMeter.Status(0, 100, false, 1_000_000, unknownMonth = true)
        assertTrue(wire.send().exceptionOrNull() is SpendMeter.BudgetReached)
        assertEquals(0, wire.sent)
        wire.status = wire.status.copy(atMost = 700)
        assertTrue("with a bound it can", wire.send().isSuccess)
        wire.status = wire.status.copy(atMost = 999_900)
        assertTrue(wire.send().exceptionOrNull() is SpendMeter.BudgetReached)
        wire.status = SpendMeter.Status(0, 100, true, null, unknownMonth = true)
        assertTrue("no budget, nothing is blocked", wire.send().isSuccess)
        assertEquals(2, wire.sent)
    }

    @Test fun whatMayHaveBeenChargedIsRecordedWithItsBound() {
        val lost = listOf<(Request) -> Response>(broken(java.io.IOException("reset")),
            broken(java.net.SocketTimeoutException("timeout")), answered(503), answered(200, "not readable"))
        for (answer in lost) {
            val wire = Wire(answer); wire.send()
            assertEquals(listOf<Long?>(700), wire.bounds); assertTrue(wire.costs.isEmpty())
        }
        val free = listOf<(Request) -> Response>(broken(java.net.UnknownHostException("no network")),
            broken(java.net.ConnectException("refused")), answered(402), answered(429),
            broken(java.net.SocketTimeoutException("failed to connect to api")))
        for (answer in free) {
            val wire = Wire(answer); wire.send()
            assertTrue(wire.bounds.isEmpty() && wire.costs.isEmpty())
        }
    }

    @Test fun twoRequestsAtOnceDoNotPassABudgetTogether() {
        var inner: Result<Unit>? = null
        lateinit var wire: Wire
        wire = Wire { request -> if (inner == null) { inner = Result.success(Unit); inner = wire.send() }
            answered(200, body)(request) }
        // Each request alone fits (100 + 700 <= 1000); both together do not.
        wire.status = SpendMeter.Status(0, 100, false, 1_000)
        assertTrue(wire.send().isSuccess)
        assertTrue("700 are on their way", inner?.exceptionOrNull() is SpendMeter.BudgetReached)
        assertTrue("it arrived, so the next may go", wire.send().isSuccess)
    }

    @Test fun nextRequestBoundMustFitRemainingConfiguredBudget() {
        val wire = Wire(answered(200, body))
        wire.status = SpendMeter.Status(0, 400, false, 1_000)
        assertTrue(wire.send().exceptionOrNull() is SpendMeter.BudgetReached)
        assertEquals(0, wire.sent)
        wire.status = SpendMeter.Status(0, 300, false, 1_000)
        assertTrue("300 + 700 equals the cap and fits", wire.send().isSuccess)
        assertEquals(1, wire.sent)
    }

    @Test fun configuredCapCannotAuthorizeARequestWithoutKnownUpperBound() {
        val sent = intArrayOf(0)
        val client = okhttp3.OkHttpClient.Builder()
            .addInterceptor(SpendInterceptor({ SpendMeter.Status(0, 0, false, 1_000_000) }, { _, _ -> }, { "budget" }))
            .addInterceptor { sent[0]++; answered(200, body)(it.request()) }.build()
        val unbounded = Request.Builder().url("https://api.deepseek.com/v1").build()
        val refusal = runCatching { client.newCall(unbounded).execute().close() }.exceptionOrNull()
        assertTrue(refusal is SpendMeter.BudgetReached)
        assertEquals(0, sent[0])
    }

    @Test fun anOverflowingSumIsRefusedNotWrapped() {
        val wire = Wire(answered(200, body))
        wire.status = SpendMeter.Status(0, Long.MAX_VALUE - 10, false, Long.MAX_VALUE)
        assertTrue(wire.send().exceptionOrNull() is SpendMeter.BudgetReached)
        assertEquals(0, wire.sent)
    }

    @Test fun withoutABudgetAnUnboundedRequestStillGoes() {
        val sent = intArrayOf(0)
        val client = okhttp3.OkHttpClient.Builder()
            .addInterceptor(SpendInterceptor(
                { SpendMeter.Status(0, 999, true, null, unknownMonth = true) }, { _, _ -> }, { "x" }))
            .addInterceptor { sent[0]++; answered(200, body)(it.request()) }.build()
        client.newCall(Request.Builder().url("https://api.deepseek.com/v1").build()).execute().close()
        assertEquals(1, sent[0])
    }
}
