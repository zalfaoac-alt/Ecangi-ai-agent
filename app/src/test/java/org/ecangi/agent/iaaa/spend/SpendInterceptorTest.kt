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
            .tag(AuditPaidCalls::class.java, audit).tag(SpendBound::class.java, SpendBound(100_000)).build()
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

    /** Owner's rule of 31 December 2026: inside his budget nothing is asked; without one no paid request leaves. */
    @Test fun everyReplyIsMeteredInDollarsAndNothingLeavesWithoutABudget() {
        val recorded = mutableListOf<Long?>()
        val chain = Chain(body)
        var status = SpendMeter.Status(0, 900_000_000, false, 901_000_000)
        val meter = SpendInterceptor({ status }, { _, m -> recorded += m }, { "no budget set" }, { at })
        meter.intercept(chain)
        assertEquals(1, chain.sent)
        assertEquals(listOf<Long?>(92_400L), recorded)
        status = status.copy(budget = null)
        val refusal = runCatching { meter.intercept(chain) }.exceptionOrNull()
        assertEquals("no budget set", (refusal as SpendMeter.BudgetReached).text)
        assertEquals(1, chain.sent)
    }

    @Test fun aReplyCrossingTheMonthBoundaryIsRecordedAgainstThePeriodThatAdmittedIt() {
        val start = Instant.parse("2026-12-31T23:59:50Z")
        val end = Instant.parse("2027-01-01T00:00:10Z")
        var now = start
        val recorded = mutableListOf<Pair<Instant, Long?>>()
        val admitted = mutableListOf<Instant>()
        val meter = SpendInterceptor({ error("must use the sampled admission time") },
            { whenSent, cost -> recorded += whenSent to cost },
            { "fixture" }, { now },
            admission = SpendInterceptor.Admission({ admitted += it; SpendMeter.Status(0, 0, false, 1_000) }))
        val client = okhttp3.OkHttpClient.Builder().addInterceptor(meter).addInterceptor { chain ->
            now = end
            answered(200, body)(chain.request())
        }.build()
        client.newCall(Request.Builder().url("https://api.deepseek.com/chat/completions")
                .tag(SpendBound::class.java, SpendBound(700)).build()).execute().close()
        assertEquals(listOf(start), admitted)
        assertEquals(start, recorded.single().first)
        assertTrue(recorded.single().second!! > 0)
    }

    @Test fun unknownAndStreamedRepliesUseTheOriginalAdmissionTime() {
        val start = Instant.parse("2026-12-31T23:59:50Z")
        val end = Instant.parse("2027-01-01T00:00:10Z")
        for (code in listOf(200, 503)) {
            var now = start
            val costs = mutableListOf<Pair<Instant, Long?>>()
            val meter = SpendInterceptor({ SpendMeter.Status(0, 0, false, 1_000_000) },
                { whenSent, cost -> costs += whenSent to cost }, { "fixture" }, { now })
            val client = okhttp3.OkHttpClient.Builder().addInterceptor(meter).addInterceptor { chain ->
                now = end
                if (code == 503) answered(code)(chain.request()) else
                    Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                        .code(200).message("OK").body(("data: " + body + "\n\ndata: [DONE]\n\n")
                            .toResponseBody("text/event-stream".toMediaType())).build()
            }.build()
            client.newCall(Request.Builder().url("https://api.deepseek.com/chat/completions")
                .tag(SpendBound::class.java, SpendBound(700)).build()).execute().use {
                it.body?.string()
            }
            assertEquals(start, costs.single().first)
            if (code == 200) assertTrue(costs.single().second!! > 0) else assertEquals(null, costs.single().second)
        }
    }

    @Test fun aReachedBudgetStopsTheCallBeforeItIsSentAndSaysWhy() {
        val chain = Chain(body)
        try {
            SpendInterceptor({ SpendMeter.Status(0, 20_000_000, false, 20_000_000) }, { _, _ -> },
                { "DeepSeek budget reached" }, { at })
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
        SpendInterceptor({ SpendMeter.Status(0, 0, false, 1_000_000) }, { _, m -> recorded += m }, { "x" }, { at })
            .intercept(Chain(body.replace("deepseek-flash", "mystery")))
        assertEquals(listOf<Long?>(null), recorded)
    }

    @Test fun aReplyWithoutUsageIsRecordedAsUnavailableNotZero() {   // GPT SPM-04
        val recorded = mutableListOf<Long?>()
        SpendInterceptor({ SpendMeter.Status(0, 0, false, 1_000_000) }, { _, m -> recorded += m }, { "x" }, { at })
            .intercept(Chain("""{"model":"deepseek-flash","choices":[]}"""))
        assertEquals(listOf<Long?>(null), recorded)
    }
    @Test fun taggedRequestsMustFitTheWholeRunAndUnknownUsageStopsTheNextDispatch() {
        val directory = java.nio.file.Files.createTempDirectory("eagle-audit-interceptor").toFile()
        try {
            val ledger = AuditSpendLedger(directory.resolve("budget"))
            val cost = SpendMeter.DEEPSEEK
            val plan = listOf(AuditPaidCalls.Allowance(cost, 100_000L), AuditPaidCalls.Allowance(cost, 100_000L),
                AuditPaidCalls.Allowance(cost, 100_000L))
            val estimate = AuditRunPolicy.Estimate(mapOf(cost to 300_000L),
                3, SpendMeter.PRICE_TABLE_VERSION)
            val run = AuditPaidCalls.open(ledger, plan, estimate, estimate)
            val interceptor = SpendInterceptor({ SpendMeter.Status(0, 0, false, 1_000_000) },
                { _, _ -> }, { "x" }, { at })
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
            assertTrue(runCatching { AuditPaidCalls.open(ledger, plan, estimate,
                estimate) }.exceptionOrNull() is SpendMeter.BudgetReached)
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

    private class Wire(private val bound: SpendBound? = SpendBound(700), private val answer: (Request) -> Response) {
        var sent = 0
        val costs = mutableListOf<Long?>()
        val bounds = mutableListOf<Long?>()
        var status = SpendMeter.Status(0, 0, false, 1_000_000)
        val meter = SpendInterceptor({ status }, { _, m -> costs += m }, { "budget" },
            unknown = { _, m -> bounds += m })
        private val client = okhttp3.OkHttpClient.Builder().addInterceptor(meter)
            .addInterceptor { sent++; answer(it.request()) }.build()
        fun send() = runCatching { client.newCall(Request.Builder().url("https://api.deepseek.com/v1")
            .tag(SpendBound::class.java, bound).build()).execute().close() }
    }

    /** Dot's cases of 25 December 2026. */
    @Test fun aBudgetCannotBeKeptOverACostNobodyCanBound() {
        val wire = Wire(answer = answered(200, body))
        wire.status = SpendMeter.Status(0, 100, false, 1_000_000, unknownMonth = true)
        assertTrue(wire.send().exceptionOrNull() is SpendMeter.BudgetReached)
        assertEquals(0, wire.sent)
        wire.status = wire.status.copy(atMost = 700)
        assertTrue("with a bound it can", wire.send().isSuccess)
        wire.status = wire.status.copy(atMost = 999_201)
        assertTrue(wire.send().exceptionOrNull() is SpendMeter.BudgetReached)
        wire.status = SpendMeter.Status(0, 100, true, null, unknownMonth = true)
        assertTrue("no budget, nothing leaves", wire.send().exceptionOrNull() is SpendMeter.BudgetReached)
        assertEquals(1, wire.sent)
    }

    @Test fun whatMayHaveBeenChargedIsRecordedWithItsBound() {
        val lost = listOf<(Request) -> Response>(broken(java.io.IOException("reset")),
            broken(java.net.SocketTimeoutException("timeout")), answered(503), answered(200, "not readable"))
        for (answer in lost) {
            val wire = Wire(answer = answer); wire.send()
            assertEquals(listOf<Long?>(700), wire.bounds); assertTrue(wire.costs.isEmpty())
        }
        val free = listOf<(Request) -> Response>(broken(java.net.UnknownHostException("no network")),
            broken(java.net.ConnectException("refused")), answered(402), answered(429),
            broken(java.net.SocketTimeoutException("failed to connect to api")))
        for (answer in free) {
            val wire = Wire(answer = answer); wire.send()
            assertTrue(wire.bounds.isEmpty() && wire.costs.isEmpty())
        }
    }

    @Test fun twoRequestsAtOnceDoNotPassABudgetTogether() {
        var inner: Result<Unit>? = null
        lateinit var wire: Wire
        wire = Wire { request -> if (inner == null) { inner = Result.success(Unit); inner = wire.send() }
            answered(200, body)(request) }
        wire.status = SpendMeter.Status(0, 100, false, 1_000)
        assertTrue(wire.send().isSuccess)
        assertTrue("700 are on their way", inner?.exceptionOrNull() is SpendMeter.BudgetReached)
        assertTrue("it arrived, so the next may go", wire.send().isSuccess)
    }

    @Test fun aRequestLeavesOnlyWhenTheMostItCanCostStillFits() {
        val wire = Wire(answer = answered(200, body))
        wire.status = SpendMeter.Status(0, 400, false, 1_000)
        assertTrue(wire.send().exceptionOrNull() is SpendMeter.BudgetReached)
        wire.status = SpendMeter.Status(0, 300, false, 1_000)
        assertTrue("to the last cent", wire.send().isSuccess)
        val unpriced = Wire(bound = null, answer = answered(200, body))
        unpriced.status = SpendMeter.Status(0, 0, false, 1_000)
        assertTrue("nobody can say what it costs", unpriced.send().exceptionOrNull() is SpendMeter.BudgetReached)
        unpriced.status = SpendMeter.Status(0, 0, false, null)
        assertTrue("no budget, nothing leaves", unpriced.send().exceptionOrNull() is SpendMeter.BudgetReached)
        assertEquals(listOf(1, 0), listOf(wire.sent, unpriced.sent))
    }

    /** Every model Eagle asks DeepSeek for has a price, so his budget never closes it for want of one. */
    @Test fun everyDeepSeekModelInUseHasABound() {
        val used = org.ecangi.agent.iaaa.DeepSeekNativeProvider.DEFAULT_MODELS +
            org.ecangi.agent.iaaa.cognitive.DeepThinking.MODELS
        assertTrue(used.all { SpendBound.of(it, 1_000, 8_192) != null })
    }

    @Test fun aStreamThatWasCutIsCountedAtItsBoundAndNoLongerOnItsWay() {
        fun stream(text: String) = { request: Request -> Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
            .code(200).message("OK").header("Content-Type", "text/event-stream")
            .body(text.toResponseBody("text/event-stream".toMediaType())).build() }
        val cut = Wire(answer = stream("data: {\"choices\":[]}\n\n"))
        cut.status = SpendMeter.Status(0, 0, false, 1_000)
        repeat(2) { assertTrue("the one before has arrived", cut.send().isSuccess) }
        assertEquals(listOf<Long?>(700, 700), cut.bounds)
        val whole = Wire(answer = stream("data: $body\n\n"))
        assertTrue(whole.send().isSuccess)
        assertTrue(whole.bounds.isEmpty() || whole.costs.isEmpty())
    }
}
