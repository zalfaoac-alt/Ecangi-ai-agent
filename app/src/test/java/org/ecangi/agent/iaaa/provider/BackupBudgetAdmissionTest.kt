package org.ecangi.agent.iaaa.provider
import android.content.SharedPreferences
import java.lang.reflect.Proxy
import java.util.concurrent.ConcurrentHashMap
import org.ecangi.agent.iaaa.spend.SpendMeter
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.time.ZoneOffset
import org.json.JSONArray
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
private fun preferences(): SharedPreferences {
    val stored = ConcurrentHashMap<String, Any>()
    return Proxy.newProxyInstance(SharedPreferences::class.java.classLoader,
        arrayOf(SharedPreferences::class.java)) { _, method, args ->
        when (method.name) {
            "getLong", "getBoolean" -> stored[args[0] as String] ?: args[1]
            "edit" -> {
                val writes = mutableMapOf<String, Any?>()
                Proxy.newProxyInstance(SharedPreferences.Editor::class.java.classLoader,
                    arrayOf(SharedPreferences.Editor::class.java)) { proxy, edit, values ->
                    when (edit.name) {
                        "putLong", "putBoolean" -> { writes[values[0] as String] = values[1]; proxy }
                        "remove" -> { writes[values[0] as String] = null; proxy }
                        "apply", "commit" -> {
                            writes.forEach { (k, v) -> if (v == null) stored.remove(k) else stored[k] = v }
                            if (edit.name == "commit") true else null
                        }
                        else -> error("Unexpected preference editor method")
                    }
                }
            }
            else -> error("Unexpected preference method")
        }
    } as SharedPreferences
}
class BackupBudgetAdmissionTest {
    private suspend fun scenario(initialCap: Double?, enableCap: Boolean = false,
                                 cancelQueued: Boolean = false, unknown: Boolean = false) = coroutineScope {
        val prefs = preferences()
        val store = SpendMeter.Store(prefs, ZoneOffset.UTC)
        store.setBudget(SpendMeter.BACKUP, initialCap)
        val release = CountDownLatch(1)
        MockWebServer().use { server ->
            server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    if (request.sequenceNumber == 0) check(release.await(5, TimeUnit.SECONDS))
                    val usage = if (unknown) "" else """, "usage":{"prompt_tokens":1,"completion_tokens":0}"""
                    return MockResponse().setBody("""{"choices":[{"message":{"content":"ok"}}]$usage}""")
                }
            }
            val model = checkNotNull(BackupModel.of("Mock", "https://dummy.example/v1", "m", "1", "1"))
            val http = OkHttpClient.Builder().addInterceptor { chain ->
                chain.proceed(chain.request().newBuilder().url(server.url("/v1/chat/completions")).build())
            }.build()
            fun provider() = OpenAiCompatibleProvider(model, "dummy",
                BackupMind.meter(SpendMeter.Store(prefs, ZoneOffset.UTC), { "Unknown" }, { "Reached" }), http)
            val a = provider()
            val b = provider()
            val x = async { runCatching { a.complete(JSONArray(), JSONArray(), "auto") } }
            val first = withContext(Dispatchers.IO) { server.takeRequest(3, TimeUnit.SECONDS) }
            if (first == null) { release.countDown(); error("First request never dispatched") }
            if (enableCap) store.setBudget(SpendMeter.BACKUP, 0.000001)
            val y = async { runCatching { b.complete(JSONArray(), JSONArray(), "auto") } }
            val second = try {
                withContext(Dispatchers.IO) { server.takeRequest(600, TimeUnit.MILLISECONDS) }
            } finally {
                if (cancelQueued) y.cancel()
                release.countDown()
            }
            assertTrue(x.await().isSuccess)
            if (cancelQueued) {
                y.cancelAndJoin()
                assertNull(second)
                assertEquals(1, server.requestCount)
            } else if (initialCap != null || enableCap) {
                val result = y.await()
                assertNull("A second request reached wire before the first settled", second)
                if (!unknown && initialCap == 0.000002) {
                    assertTrue(result.isSuccess)
                    assertEquals(2, server.requestCount)
                    assertEquals(2L, store.status(SpendMeter.BACKUP).month)
                } else {
                    assertTrue(result.exceptionOrNull() is SpendMeter.BudgetReached)
                    assertEquals(1, server.requestCount)
                    if (unknown) assertTrue(store.status(SpendMeter.BACKUP).unknownMonth)
                    else assertEquals(1L, store.status(SpendMeter.BACKUP).month)
                }
            } else {
                assertNotNull("No cap must preserve concurrency", second)
                assertTrue(y.await().isSuccess)
                assertEquals(2, server.requestCount)
            }
        }
    }

    @Test fun cappedRequestsSerializeAcrossProviderInstances() = runBlocking { scenario(0.000001) }
    @Test fun noCapDoesNotSerializeIndependentRequests() = runBlocking { scenario(null) }
    @Test fun newCapWaitsForPreviouslyUncappedRequest() = runBlocking { scenario(null, enableCap = true) }
    @Test fun cancellationWhileQueuedNeverDispatches() = runBlocking { scenario(0.000001, cancelQueued = true) }
    @Test fun remainingBudgetPermitsSecondRequestAfterSettlement() = runBlocking { scenario(0.000002) }
    @Test fun unknownCostBlocksQueuedRequestUnderCap() = runBlocking { scenario(0.000002, unknown = true) }
}
