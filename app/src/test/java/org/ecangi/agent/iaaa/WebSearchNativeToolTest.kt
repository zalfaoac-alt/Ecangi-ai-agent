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

    @Test fun realDuckDuckGoRedirectLinksAreDecodedAndAdsSkipped() = runBlocking {
        val html = """
            <a rel="nofollow" class="result__a" href="//duckduckgo.com/y.js?ad_domain=shop.example&amp;ad_provider=b">Ad</a>
            <a rel="nofollow" class="result__a" href="//duckduckgo.com/l/?uddg=https%3A%2F%2Fen.wikipedia.org%2Fwiki%2FBeirut&amp;rut=abc">Beirut - Wikipedia</a>
            <a rel="nofollow" class="result__a" href="//duckduckgo.com/l/?uddg=https%3A%2F%2Fexample.org%2Fa%3Fx%3D1%26y%3D2&amp;rut=def">With query</a>
            <a rel="nofollow" class="result__a" href="//duckduckgo.com/l/?uddg=http%3A%2F%2Fplain.example%2F&amp;rut=ghi">Plain http</a>
        """.trimIndent()
        val tool = WebSearchNativeTool(client { 200 to html })
        val rows = JSONObject(tool.execute(JSONObject().put("query", "beirut population"))).getJSONArray("results")
        assertEquals(2, rows.length())
        assertEquals("https://en.wikipedia.org/wiki/Beirut", rows.getJSONObject(0).getString("url"))
        assertEquals("https://example.org/a?x=1&y=2", rows.getJSONObject(1).getString("url"))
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

    @Test fun localizedWikipediaFallbackUsesMatchingHostAndResultUrl() = runBlocking {
        val cases = listOf("عدد سكان لبنان" to "ar.wikipedia.org",
            "population du Liban" to "fr.wikipedia.org", "Lebanon population" to "en.wikipedia.org")
        for ((query, expectedHost) in cases) {
            val hosts = mutableListOf<String>()
            val tool = WebSearchNativeTool(client { host ->
                hosts.add(host)
                if (host.contains("duckduckgo")) 403 to "blocked"
                else 200 to """{"batchcomplete":"","query":{"searchinfo":{"totalhits":1},"search":[{"ns":0,"title":"Lebanon","pageid":123,"size":456,"wordcount":78,"snippet":"Lebanon","timestamp":"2025-01-01T00:00:00Z"}]}}"""
            })
            val output = JSONObject(tool.execute(JSONObject().put("query", query)))
            assertEquals(expectedHost, hosts.last())
            assertEquals("wikipedia", output.getString("source"))
            assertEquals("https://$expectedHost/?curid=123",
                output.getJSONArray("results").getJSONObject(0).getString("url"))
        }
    }

    @Test fun bothProvidersFailWithoutCrashing() = runBlocking {
        val tool = WebSearchNativeTool(client { 503 to "unavailable" })
        val output = JSONObject(tool.execute(JSONObject().put("query", "recent events")))
        assertEquals("none", output.getString("source"))
        assertEquals(0, output.getJSONArray("results").length())
        assertTrue(output.getString("note").contains("unavailable"))
    }

    @Test fun completeProviderOutageIsAReportedToolFailureNotJustAnEmptySearch() = runBlocking {
        val hosts = mutableListOf<String>()
        val tool = WebSearchNativeTool(client { host -> hosts.add(host); 503 to "unavailable" }, tavilyKey = { "" })
        val call = NativeToolCall("outage", "web_search", """{"query":"recent events"}""")
        val receipt = ReturnedToolResult.record(call, tool.execute(JSONObject(call.arguments)))
        assertEquals(listOf("html.duckduckgo.com", "en.wikipedia.org"), hosts)
        assertTrue(receipt.transportSuccess)
        assertEquals(false, receipt.success)
        assertEquals(0, JSONObject(receipt.output).getJSONArray("results").length())
    }

    @Test fun invalidQueryDoesNotRunAnyProviderOrReportSuccess() = runBlocking {
        val tool = WebSearchNativeTool(client { error("Unexpected provider call") }, tavilyKey = { error("Unexpected key access") })
        val call = NativeToolCall("invalid", "web_search", """{"query":"?"}""")
        val receipt = ReturnedToolResult.record(call, tool.execute(JSONObject(call.arguments)))
        assertTrue(receipt.transportSuccess)
        assertEquals(false, receipt.success)
        assertEquals("Invalid search query", JSONObject(receipt.output).getString("note"))
    }

    @Test fun aValidEmptyProviderResponseIsNotMisreportedAsAnOutage() = runBlocking {
        val tool = WebSearchNativeTool(client { host ->
            if (host.contains("duckduckgo")) 403 to "blocked" else 200 to """{"query":{"search":[]}}"""
        }, tavilyKey = { "" })
        val call = NativeToolCall("empty", "web_search", """{"query":"recent events"}""")
        val receipt = ReturnedToolResult.record(call, tool.execute(JSONObject(call.arguments)))
        assertTrue(receipt.success)
        val output = JSONObject(receipt.output)
        assertEquals("wikipedia", output.getString("source"))
        assertEquals(0, output.getJSONArray("results").length())
    }

    private val tavilyJson = """{"results":[{"title":"INSEE Lyon","url":"https://www.insee.fr/fr/statistiques/1405599?geo=COM-69123","content":"Population municipale 519 127","score":0.9},{"title":"Ad","url":"http://insecure.example","content":"x"}]}"""

    @Test fun tavilyIsUsedFirstWhenAKeyIsSaved() = runBlocking {
        val hosts = mutableListOf<String>()
        val tool = WebSearchNativeTool(client { host -> hosts.add(host); 200 to tavilyJson }, tavilyKey = { "key" })
        val output = JSONObject(tool.execute(JSONObject().put("query", "population Lyon INSEE")))
        assertEquals("tavily", output.getString("source"))
        assertEquals(listOf("api.tavily.com"), hosts)
        val results = output.getJSONArray("results")
        assertEquals(1, results.length())
        assertTrue(results.getJSONObject(0).getString("url").startsWith("https://www.insee.fr/"))
        assertTrue(!output.toString().contains("key\""))
    }

    @Test fun tavilyQuotaOrFailureFallsBackToKeylessSearch() = runBlocking {
        val tool = WebSearchNativeTool(client { host ->
            when {
                host == "api.tavily.com" -> 432 to "plan limit"
                host.contains("duckduckgo") -> 403 to "blocked"
                else -> 200 to """{"query":{"search":[{"title":"Lyon","pageid":7,"snippet":"Ville"}]}}"""
            }
        }, tavilyKey = { "key" })
        assertEquals("wikipedia", JSONObject(tool.execute(JSONObject().put("query", "Lyon"))).getString("source"))
    }

    @Test fun noKeyMeansTavilyIsNeverCalled() = runBlocking {
        val hosts = mutableListOf<String>()
        val tool = WebSearchNativeTool(client { host -> hosts.add(host); 503 to "down" }, tavilyKey = { " " })
        tool.execute(JSONObject().put("query", "Lyon"))
        assertTrue(hosts.none { it == "api.tavily.com" })
    }
}
