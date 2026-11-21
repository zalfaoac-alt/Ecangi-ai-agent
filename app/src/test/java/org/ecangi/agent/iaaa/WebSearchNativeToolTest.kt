package org.ecangi.agent.iaaa

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.cancelAndJoin
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

class WebSearchNativeToolTest {
    private fun client(handler: (String) -> Pair<Int, String>): OkHttpClient =
        OkHttpClient.Builder().addInterceptor(Interceptor { chain ->
            val (code, body) = handler(chain.request().url.host)
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(code).message("mock").body(body.toResponseBody()).build()
        }).build()

    @Test fun cancellationCancelsInFlightSearchCall() = runBlocking {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val observed = AtomicReference<okhttp3.Call>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            observed.set(chain.call())
            entered.countDown()
            release.await(5, TimeUnit.SECONDS)
            throw IOException("test call released")
        }.build()
        val tool = WebSearchNativeTool(client)
        val job = launch(Dispatchers.Default) {
            tool.execute(JSONObject().put("query", "climate report"))
        }
        try {
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            job.cancelAndJoin()
            assertTrue("Search HTTP Call must be cancelled", observed.get().isCanceled())
        } finally {
            release.countDown()
        }
    }

    @Test fun duckDuckGoResultsAreReturned() = runBlocking {
        val tool = WebSearchNativeTool(client {
            200 to """<a class="result__a" href="https://example.org">Example result</a>"""
        })
        val output = JSONObject(tool.execute(JSONObject().put("query", "example query")))
        assertEquals("duckduckgo", output.getString("source"))
        assertEquals("Example result", output.getJSONArray("results").getJSONObject(0).getString("title"))
    }

    @Test fun blockedPrimaryFallsBackToWikipedia() = runBlocking {
        val tool = WebSearchNativeTool(client { host ->
            if (host.contains("duckduckgo")) 403 to "blocked"
            else 200 to """{"query":{"search":[{"title":"Lebanon","pageid":123,"snippet":"Country"}]}}"""
        })
        val output = JSONObject(tool.execute(JSONObject().put("query", "Lebanon")))
        assertEquals("wikipedia", output.getString("source"))
        assertEquals(1, output.getJSONArray("results").length())
    }

    @Test fun bothProvidersFailWithoutCrashing() = runBlocking {
        val tool = WebSearchNativeTool(client { 503 to "unavailable" })
        val output = JSONObject(tool.execute(JSONObject().put("query", "recent events")))
        assertEquals("none", output.getString("source"))
        assertEquals(0, output.getJSONArray("results").length())
        assertTrue(output.getString("note").contains("unavailable"))
    }
}
