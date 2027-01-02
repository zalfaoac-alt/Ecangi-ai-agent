package org.ecangi.agent.iaaa

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.ecangi.agent.iaaa.provider.FreeFirstRoute
import org.ecangi.agent.iaaa.provider.PaidFirstRoute
import org.ecangi.agent.iaaa.provider.PrimaryRest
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

/** Real paid-first routing and both actual interceptors; only synthetic transport callbacks. */
class ProviderAuthorityDifferentialTest {
    @get:Rule val tmp = TemporaryFolder()
    private val day = LocalDate.now()
    private val prior = UsageLedger.Day(2, 30, 4, 6)
    private val message = JSONArray().put(JSONObject().put("role", "system").put("content", IAAAPrompts.OPENING +
        "rules"))
        .put(JSONObject().put("role", "user").put("content", "synthetic question"))
    private class Route(primary: LLMProvider, enabled: () -> Boolean) {
        var free = 0
        var gemini = 0
        val rest = PrimaryRest { 0L }
        val wrapper = GeminiFallbackProvider(primary, { gemini++; error("legacy fallback forbidden for this mode") },
            { true })
        init {
            wrapper.paidFirst = PaidFirstRoute(enabled, {
                listOf(FreeFirstRoute.Candidate("owner-approved-free", { true }, object : LLMProvider {
                    override suspend fun complete(messages: JSONArray, tools: JSONArray,
                        toolChoice: String): ModelTurn {
                        free++
                        return ModelTurn("synthetic free answer")
                    }
                }))
            }, { "free disabled" }, rest)
        }
    }

    @Test fun localAccountingRefusalCannotBecomePermissionForTheAuthorizedFreeRoute() = runBlocking {
        val dir = tmp.newFolder("meter")
        val held = File(tmp.root, "held")
        val file = File(dir, "usage.json")
        val ledger = UsageLedger(file)
        ledger.add(day, prior)
        var primaryWire = 0
        val client = OkHttpClient.Builder().addInterceptor(ledger).addInterceptor {
            primaryWire++
            error("wire must stay closed")
        }.build()
        val route = Route(DeepSeekNativeProvider({ "synthetic-not-real" }, client = client)) { true }
        assertTrue(dir.renameTo(held))
        dir.writeText("synthetic obstacle")
        val e = try { runCatching { ModelTransportRetry.complete(route.wrapper, message, JSONArray(), "none") }
            .exceptionOrNull() }
            finally { if (dir.isFile) assertTrue(dir.delete()); assertTrue(held.renameTo(dir)) }
        assertTrue(e is ProviderFailure.Unavailable)
        assertEquals(0, primaryWire)
        assertEquals(0, route.free)
        assertEquals(0, route.gemini)
        assertFalse(route.rest.active)
        assertEquals(UsageLedger.Measured(prior, true), ledger.measuredDay(day))
    }

    @Test fun knownBudgetRefusalMayUseOnlyCurrentlyAuthorizedFreeRouteWithoutUncertainUsage() = runBlocking {
        for (enabled in listOf(true, false)) {
            val ledger = UsageLedger(File(tmp.newFolder(), "usage.json"))
            ledger.add(day, prior)
            var primaryWire = 0
            var charge = 0
            val spend = SpendInterceptor({ SpendMeter.Status(0, 0, false, 0) }, { _, _ -> charge++ },
                { "synthetic budget" })
            val client = OkHttpClient.Builder().addInterceptor(ledger).addInterceptor(spend).addInterceptor {
                primaryWire++
                error("budget refused before wire")
            }.build()
            val route = Route(DeepSeekNativeProvider({ "synthetic-not-real" }, client = client)) { enabled }
            val result = runCatching { ModelTransportRetry.complete(route.wrapper, message, JSONArray(), "none") }
            if (enabled) assertTrue(result.getOrThrow().content.orEmpty().contains("synthetic free answer"))
            else assertTrue(result.exceptionOrNull() is ProviderFailure.Unavailable)
            assertEquals(if (enabled) 1 else 0, route.free)
            assertEquals(0, route.gemini)
            assertEquals(0, primaryWire)
            assertEquals(0, charge)
            assertFalse(route.rest.active)
            assertEquals(UsageLedger.Measured(prior, true), ledger.measuredDay(day))
        }
    }
}
