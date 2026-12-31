package org.ecangi.agent.iaaa.overnight

import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.ecangi.agent.iaaa.GeminiFallbackProvider
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.spend.SpendMeter
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class OvernightAuthorizationTest {
    @get:Rule val temp = TemporaryFolder()
    private var queued: String? = SpendMeter.DEEPSEEK
    private var primary = SpendMeter.DEEPSEEK
    private var active = true
    private var meter = SpendMeter.Status(0, 0, false, BUDGET)
    private val auth = OvernightAuthorization({ queued }, { primary }, { meter }, { active })

    @Test fun noSecondaryDispatchOnCredentialBalanceOrRateFailures() = runBlocking {
        var secondaryCalls = 0
        var primaryCalls = 0
        for (code in FAILURE_CODES) {
            val priorSecondaryCalls = secondaryCalls
            val failing = object : LLMProvider {
                override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
                    primaryCalls++
                    throw IOException("HTTP $code")
                }
            }
            val chatFallback = GeminiFallbackProvider(failing, {
                secondaryCalls++
                """{"candidates":[{"content":{"parts":[{"text":"fallback response"}]}}]}"""
            }, { true })
            val rejected = runCatching { auth.model(chatFallback).complete(JSONArray(), JSONArray(), "none") }
            assertTrue(rejected.exceptionOrNull() is OvernightAuthorization.Refused)
            val failure = runCatching { auth.model(failing).complete(JSONArray(), JSONArray(), "none") }
            assertEquals("HTTP $code", failure.exceptionOrNull()?.message)
            assertEquals(priorSecondaryCalls, secondaryCalls)
            // Foreground fallback is preserved, unlike overnight.
            val chat = JSONArray().put(org.json.JSONObject().put("role", "system")
                .put("content", org.ecangi.agent.iaaa.IAAAPrompts.OPENING))
            val foreground = chatFallback.complete(chat, JSONArray(), "none").content.orEmpty()
            assertTrue(foreground.contains("fallback response"))
        }
        assertEquals(FAILURE_CODES.size, secondaryCalls)
        assertEquals(FAILURE_CODES.size * 2, primaryCalls)
    }

    @Test fun providerIdentityBudgetAndActivityAreCheckedOnEveryModelCall() = runBlocking {
        var calls = 0
        val model = auth.model(object : LLMProvider {
            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn =
                ModelTurn("ok").also { calls++ }
        })
        suspend fun attempt() = runCatching { model.complete(JSONArray(), JSONArray(), "none") }
        assertEquals("ok", attempt().getOrThrow().content)
        queued = null
        assertTrue(attempt().exceptionOrNull() is OvernightAuthorization.Refused)
        queued = SpendMeter.DEEPSEEK
        primary = "other"
        assertTrue(attempt().exceptionOrNull() is OvernightAuthorization.Refused)
        primary = SpendMeter.DEEPSEEK
        meter = meter.copy(budget = BUDGET, unknownMonth = true)
        assertTrue(attempt().exceptionOrNull() is OvernightAuthorization.Refused)
        meter = meter.copy(unknownMonth = false, month = BUDGET)
        assertTrue(attempt().exceptionOrNull() is SpendMeter.BudgetReached)
        meter = meter.copy(month = 0)
        active = false
        assertTrue(attempt().exceptionOrNull() is OvernightAuthorization.Refused)
        assertEquals(1, calls)
    }

    @Test fun withoutHisBudgetNoPaidRequestLeavesAndInsideItNothingIsAsked() = runBlocking {
        var calls = 0
        val model = auth.model(object : LLMProvider {
            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn =
                ModelTurn("ok").also { calls++ }
        })
        meter = SpendMeter.Status(day = 5, month = 900_000_000L, unknownToday = false, budget = null)
        assertTrue(runCatching { model.complete(JSONArray(), JSONArray(), "none") }
            .exceptionOrNull() is SpendMeter.BudgetReached)
        assertEquals(0, calls)
        meter = SpendMeter.Status(0, 0, false, BUDGET)
        assertEquals("ok", model.complete(JSONArray(), JSONArray(), "none").content)
        meter = meter.copy(unknownMonth = true, unknownToday = true)
        // A budget the owner did set is still enforced, and unknown usage under it still refuses.
        meter = meter.copy(budget = BUDGET)
        val refused = runCatching { model.complete(JSONArray(), JSONArray(), "none") }.exceptionOrNull()
        assertEquals(OvernightAuthorization.UNKNOWN_BUDGET, (refused as OvernightAuthorization.Refused).code)
        // Provider identity and the module switch still apply with no budget.
        meter = SpendMeter.Status(0, 0, false, null)
        active = false
        assertTrue(runCatching { auth.requireAuthorized() }.exceptionOrNull() is OvernightAuthorization.Refused)
        assertTrue("a free service stops too",
            runCatching { auth.requireRunning() }.exceptionOrNull() is OvernightAuthorization.Refused)
        assertEquals(1, calls)
    }

    @Test fun aWireFailureIsRecordedAsUnknownUsageAndNeverInventedAsCost() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setSocketPolicy(okhttp3.mockwebserver.SocketPolicy.DISCONNECT_AT_START))
            val unknown = mutableListOf<String>()
            val client = OkHttpClient.Builder().addNetworkInterceptor(auth.wireGuard { unknown += it })
                .retryOnConnectionFailure(false).build()
            val request = Request.Builder().url(server.url("/model")).post(
                """{"model":"deepseek-chat"}""".toRequestBody("application/json".toMediaType())).build()
            assertTrue(runCatching { client.newCall(request).execute().close() }.exceptionOrNull() is IOException)
            assertEquals(listOf(SpendMeter.DEEPSEEK), unknown)
        }
    }

    @Test fun oldPlanCannotAuthorizeProviderAndExplicitBindingSurvivesRestart() {
        val file = File(temp.root, "overnight.json")
        file.writeText("""{"queue":["old"],"lease":""}""")
        queued = OvernightStore(file).snapshot().providers["old"]
        assertNull(queued)
        assertTrue(runCatching { auth.requireAuthorized() }.exceptionOrNull() is OvernightAuthorization.Refused)
        OvernightStore(file).enqueue("old", SpendMeter.DEEPSEEK)
        queued = OvernightStore(file).snapshot().providers["old"]
        assertEquals(SpendMeter.DEEPSEEK, auth.requireAuthorized())
    }

    @Test fun unknownModelIsBlockedAtWireAndUnknownReplyCostBlocksTheNextRequest() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(HTTP_OK).setBody("""{"choices":[]}"""))
            val markUnknown: (String) -> Unit = { meter = meter.copy(unknownMonth = true) }
            val client = OkHttpClient.Builder().addNetworkInterceptor(auth.wireGuard(markUnknown))
                .addInterceptor(auth.responseGuard(markUnknown)).retryOnConnectionFailure(false).build()
            fun request(model: String) = Request.Builder().url(server.url("/model")).post(
                """{"model":"$model"}""".toRequestBody("application/json".toMediaType())
            ).build()
            assertTrue(runCatching { client.newCall(request("unknown-price")).execute().close() }
                .exceptionOrNull() is OvernightAuthorization.Refused)
            assertEquals(0, server.requestCount)
            client.newCall(request("deepseek-chat")).execute().close()
            assertEquals(1, server.requestCount)
            assertTrue(meter.unknownMonth)
            assertTrue(runCatching { client.newCall(request("deepseek-chat")).execute().close() }
                .exceptionOrNull() is OvernightAuthorization.Refused)
            assertEquals(1, server.requestCount)
        }
    }
    private companion object {
        val FAILURE_CODES = listOf(401, 402, 429)
        const val BUDGET = 1000L
        const val HTTP_OK = 200
    }
}
