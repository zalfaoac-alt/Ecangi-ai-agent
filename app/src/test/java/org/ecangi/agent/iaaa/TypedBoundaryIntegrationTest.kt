package org.ecangi.agent.iaaa

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.Protocol
import okhttp3.ResponseBody.Companion.toResponseBody
import org.ecangi.agent.iaaa.spend.SpendInterceptor
import org.ecangi.agent.iaaa.spend.SpendMeter
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.LocalDate
import java.util.concurrent.atomic.AtomicInteger

/** Cross-boundary witnesses, actual production routing and ledger, external providers are never called. */
class TypedBoundaryIntegrationTest {
    @get:Rule val tmp = TemporaryFolder()
    private val today = LocalDate.now()
    private val prior = UsageLedger.Day(2, 30, 4, 6)
    private val messages = JSONArray().put(JSONObject().put("role", "system").put("content", IAAAPrompts.OPENING +
        "rules"))
        .put(JSONObject().put("role", "user").put("content", "synthetic public arithmetic"))
    private fun response(request: Request) = Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
        .code(200).message("synthetic").body("""{"choices":[{"finish_reason":"stop","message":{"content":"fixture"}}],"usage":{"prompt_tokens":10,"completion_tokens":2}}""".toResponseBody()).build()

    @Test fun localMeterRefusalCannotReachPrimaryTransportOrFallback() = runBlocking {
        val dir = tmp.newFolder("meter")
        val held = File(tmp.root, "meter-held")
        val file = File(dir, "usage.json")
        val ledger = UsageLedger(file)
        ledger.add(today, prior)
        val primaryWire = AtomicInteger()
        val fallbackWire = AtomicInteger()
        val client = OkHttpClient.Builder().addInterceptor(ledger).addInterceptor {
            primaryWire.incrementAndGet()
            response(it.request())
        }.build()
        val primary = DeepSeekNativeProvider({ "synthetic-key-not-real" }, client = client)
        val wrapper = GeminiFallbackProvider(primary, {
            fallbackWire.incrementAndGet()
            """{"candidates":[{"content":{"parts":[{"text":"synthetic backup"}]}}]}"""
        }, { true })
        assertTrue(dir.renameTo(held))
        dir.writeText("synthetic storage obstacle")
        val result = try {
            runCatching { ModelTransportRetry.complete(wrapper, messages, JSONArray(), "none", listOf(1L, 1L)) }
        } finally {
            if (dir.isFile) assertTrue(dir.delete()) // synthetic file only
            assertTrue(held.renameTo(dir))
        }
        assertEquals(prior, ledger.measuredDay(today).day)
        assertEquals(0, primaryWire.get())
        assertEquals("a local accounting refusal is not a provider outage", 0, fallbackWire.get())
        assertTrue("the failure must remain visible", result.isFailure)
    }

    @Test fun budgetRefusalBeforeWireMustNotPolluteTokenUncertainty() {
        val ledger = UsageLedger(File(tmp.root, "usage.json"))
        ledger.add(today, prior)
        val wire = AtomicInteger()
        val charges = AtomicInteger()
        val spend = SpendInterceptor({ SpendMeter.Status(0, 0, false, 0) },
            { _, _ -> charges.incrementAndGet() }, { "synthetic budget refusal" })
        val client = OkHttpClient.Builder().addInterceptor(ledger).addInterceptor(spend).addInterceptor {
            wire.incrementAndGet()
            response(it.request())
        }.build()
        val e = runCatching { client.newCall(Request.Builder().url("https://example.invalid").build()).execute()
            .close() }.exceptionOrNull()
        assertTrue(e is SpendMeter.BudgetReached)
        assertEquals(0, wire.get())
        assertEquals(0, charges.get())
        assertEquals("known local refusal cannot create a dispatched unknown token total",
            UsageLedger.Measured(prior, true), ledger.measuredDay(today))
    }

    @Test fun pendingAttemptIsPreservedAcrossMergeAndOnlyItsOwnSettlementAddsCounts() {
        val ledger = UsageLedger(File(tmp.root, "usage.json"))
        ledger.add(today, prior)
        val yesterday = today.minusDays(1)
        val imported = UsageLedger.Day(7, 80, 4, 5)
        val client = OkHttpClient.Builder().addInterceptor(ledger).addInterceptor {
            assertEquals(prior.copy(partial = true), ledger.measuredDay(today).day)
            assertFalse(ledger.measuredDay(today).complete)
            assertEquals(1, ledger.mergeDays(mapOf(today to UsageLedger.Day(88, 900, 4, 5), yesterday to imported)))
            assertEquals(prior.copy(partial = true), ledger.measuredDay(today).day)
            assertEquals(imported, ledger.measuredDay(yesterday).day)
            response(it.request())
        }.build()
        client.newCall(Request.Builder().url("https://example.invalid").build()).execute().close()
        assertEquals(UsageLedger.Measured(UsageLedger.Day(3, 40, 4, 8), true), ledger.measuredDay(today))
        assertEquals(imported, ledger.measuredDay(yesterday).day)
    }
}
