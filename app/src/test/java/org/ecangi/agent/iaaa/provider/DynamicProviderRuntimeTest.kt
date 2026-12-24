package org.ecangi.agent.iaaa.provider

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.ecangi.agent.iaaa.ProviderFailure
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DynamicProviderRuntimeTest {
    private class Records : DynamicProviderRegistry.Records {
        var data = ""
        override fun read() = data
        override fun write(value: String) { data = value }
    }
    private class Meter : ModelMeter {
        val costs = mutableListOf<Long?>()
        override fun before() = Unit
        override fun after(micros: Long?) { costs += micros }
    }

    @Test fun discoverAndUseAnUnknownEndpointWithoutAProviderNameInCode() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody(
                """{"data":[{"id":"future-llm","context_length":4096,"supported_parameters":["tools"]}]}"""))
            server.enqueue(MockResponse().setBody(
                """{"choices":[{"message":{"content":"Bonjour مرحبا"}}],"usage":{"cost":0.000123}}"""))
            val client = OkHttpClient.Builder().addInterceptor { chain ->
                chain.proceed(chain.request().newBuilder().url(server.url(chain.request().url.encodedPath)).build())
            }.build()
            val registry = DynamicProviderRegistry(Records())
            val endpoint = "https://future-model-123.example/v1"
            val model = ProviderCatalog(client).discover(endpoint, "sample-key").single()
            assertEquals("future-llm", model.id)
            assertTrue(model.tools == true)
            val p = registry.add(checkNotNull(BackupModel.of("Future model 123", endpoint, model.id, "1", "2")),
                "sample-key", true)
            val ready = registry.qualify(p, ModelExam.Result.PASSED, true)!!
            val meter = Meter()
            val transport = DynamicProviderRuntime.transport(ready, meter, client) {
                if (!registry.current(ready)) throw ProviderFailure.Unavailable("revoked")
            }
            assertEquals("Bonjour مرحبا", transport.complete(JSONArray(), JSONArray(), "none").content)
            assertEquals("/v1/models", server.takeRequest().path)
            val wire = server.takeRequest()
            assertEquals("/v1/chat/completions", wire.path)
            assertEquals("Bearer sample-key", wire.getHeader("Authorization"))
            assertEquals("future-llm", JSONObject(wire.body.readUtf8()).getString("model"))
            assertEquals(listOf<Long?>(123), meter.costs)
            registry.remove(ready.id)
            assertTrue(runCatching { transport.complete(JSONArray(), JSONArray(), "none") }.exceptionOrNull(
                ) is ProviderFailure.Unavailable)
            assertEquals(2, server.requestCount)
        }
    }

    @Test fun unknownPriceWithoutAuthorizationCannotTouchWireAndUnknownActualUsageStaysUnknown() = runBlocking {
        val registry = DynamicProviderRegistry(Records())
        val unknown = registry.add(checkNotNull(BackupModel.of("Unknown", "https://future.example/v1", "m", "0", "0")),
            "secret", false)
        var requests = 0
        val client = OkHttpClient.Builder().addInterceptor { requests++; error("must not dispatch") }.build()
        assertTrue(runCatching { DynamicProviderRuntime.transport(unknown, Meter(), client) {} }.isFailure)
        assertEquals(0, requests)
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody(
                """{"choices":[{"message":{"content":"ok"}}],"usage":{"prompt_tokens":1,"completion_tokens":1}}"""))
            val paid = registry.add(checkNotNull(BackupModel.of("Paid", "https://future.example/v1", "m", "1", "2")),
                "secret", true)
            val ready = registry.qualify(paid, ModelExam.Result.PASSED, true)!!
            val meter = Meter()
            val wire = OkHttpClient.Builder().addInterceptor { chain ->
                chain.proceed(chain.request().newBuilder().url(server.url("/v1/chat/completions")).build())
            }.build()
            DynamicProviderRuntime.transport(ready, meter, wire) {}.complete(JSONArray(), JSONArray(), "none")
            assertEquals(listOf<Long?>(null), meter.costs)
        }
    }

    @Test fun arbitraryLabelForVerifiedFreeProtocolKeepsWirePriceGuard() = runBlocking {
        val r = DynamicProviderRegistry(Records())
        val p = r.add(checkNotNull(BackupModel.of("My free provider", "https://openrouter.ai/api/v1", "anon/model:free",
            "0", "0")), "secret", false)
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody(
                """{"choices":[{"message":{"content":"free"}}],"usage":{"cost":0}}"""))
            val meter = Meter()
            val client = OkHttpClient.Builder().addInterceptor { chain ->
                chain.proceed(chain.request().newBuilder().url(server.url("/api/v1/chat/completions")).build())
            }.build()
            val transport = DynamicProviderRuntime.transport(p, meter, client) {}
            assertEquals("free", transport.complete(JSONArray(), JSONArray(), "none").content)
            assertEquals(0, JSONObject(server.takeRequest().body.readUtf8()).getJSONObject("provider").getJSONObject(
                "max_price").getInt("prompt"))
            assertEquals(listOf<Long?>(0L), meter.costs)
        }
    }
}
