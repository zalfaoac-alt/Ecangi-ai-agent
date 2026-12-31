package org.ecangi.agent.iaaa.provider

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.async
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProviderCatalogTest {
    @Test fun discoverUsesOnlyTheOwnerEndpointAndNeverSendsConversation() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""{"data":[{"id":"vendor/model","context_length":32000,
                "supported_parameters":["tools"],"pricing":{"prompt":"0.000001","completion":"0.000002"}},
                {"id":"unknown"},{"id":"vendor/model"},{"id":""}]}"""))
            val client = OkHttpClient.Builder().addInterceptor { c ->
                c.proceed(c.request().newBuilder().url(server.url("/v1/models")).build())
            }.build()
            val models = ProviderCatalog(client).discover("https://openrouter.ai/api/v1", "test-key")
            val request = server.takeRequest()
            assertEquals("GET", request.method)
            assertEquals("/v1/models", request.path)
            assertEquals("Bearer test-key", request.getHeader("Authorization"))
            assertEquals(0L, request.bodySize)
            assertEquals(listOf("vendor/model","unknown"), models.map { it.id })
            assertEquals(32000, models.first().context)
            assertEquals(true, models.first().tools)
            assertEquals(1.0, models.first().inputUsdPerMillion!!, 0.0)
            assertEquals(2.0, models.first().outputUsdPerMillion!!, 0.0)
            assertNull(models.last().tools)
            assertNull(models.last().context)
            assertNull(models.last().inputUsdPerMillion)
        }
    }

    @Test fun invalidEndpointOrKeyNeverTouchesNetwork() = runBlocking {
        var sent = 0
        val client = OkHttpClient.Builder().addInterceptor { sent++; error("unexpected") }.build()
        for ((url,key) in listOf("http://example.com/v1" to "x", "https://user:pass@example.com/v1" to "x",
            "https://example.com/v1?key=x" to "x", "https://example.com/v1" to "x\ny")) {
            assertTrue(runCatching { ProviderCatalog(client).discover(url,key) }.isFailure)
        }
        assertEquals(0,sent)
    }

    @Test fun cancelDiscoveryDoesNotPublishLateModels() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""{"data":[{"id":"late"}]}""").setBodyDelay(2, TimeUnit.SECONDS))
            val client = OkHttpClient.Builder().addInterceptor { c ->
                c.proceed(c.request().newBuilder().url(server.url("/v1/models")).build())
            }.build()
            val result = async(Dispatchers.IO) { ProviderCatalog(client).discover("https://api.example/v1","key") }
            assertNotNull(server.takeRequest(5,TimeUnit.SECONDS))
            result.cancelAndJoin()
            assertTrue(result.isCancelled)
            assertEquals(1,server.requestCount)
        }
    }

    @Test fun aRedirectAndExpiredKeyAreNotFollowedOrLogged() = runBlocking {
        MockWebServer().use { original ->
            MockWebServer().use { other ->
                original.enqueue(MockResponse().setResponseCode(307).setHeader("Location",other.url("/v1/models")))
                original.enqueue(MockResponse().setResponseCode(401).setBody("test-secret"))
                val client=OkHttpClient.Builder().addInterceptor { c ->
                    c.proceed(c.request().newBuilder().url(original.url("/v1/models")).build())
                }.build()
                val catalog=ProviderCatalog(client)
                val redirect=runCatching { catalog.discover("https://api.example/v1","test-secret") }.exceptionOrNull()
                val expired=runCatching { catalog.discover("https://api.example/v1","test-secret") }.exceptionOrNull()
                assertEquals(307,(redirect as CompatibleHttpError).code)
                assertEquals(401,(expired as CompatibleHttpError).code)
                assertFalse(expired.message.orEmpty().contains("test-secret"))
                assertEquals(0,other.requestCount)
            }
        }
    }

    @Test fun aListWithoutAnEnvelopeIsReadToo() {
        assertEquals(listOf("one"), ProviderCatalog.parse(""" [{"id":"one"}]""").map { it.id })
        assertEquals(listOf("one"), ProviderCatalog.parse("""{"data":[{"id":"one"}]}""").map { it.id })
    }
}
