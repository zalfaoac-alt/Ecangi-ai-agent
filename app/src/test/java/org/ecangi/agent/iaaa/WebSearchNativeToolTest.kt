package org.ecangi.agent.iaaa

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.cancelAndJoin
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONObject
import okio.buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

    @Test fun anOversizedSearchBodyIsNotReadUnboundedBeforeFallback() = runBlocking {
        val source = object : okio.Source {
            var served = 0L
            override fun read(sink: okio.Buffer, byteCount: Long): Long {
                val n = minOf(2_000_000L - served, byteCount)
                if (n <= 0L) return -1L
                sink.write(ByteArray(n.toInt()) { 'x'.code.toByte() })
                served += n
                return n
            }
            override fun timeout() = okio.Timeout.NONE
            override fun close() = Unit
        }
        val body = object : okhttp3.ResponseBody() {
            private val buffered = source.buffer()
            override fun contentType(): okhttp3.MediaType? = null
            override fun contentLength(): Long = -1
            override fun source(): okio.BufferedSource = buffered
        }
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val response = if (chain.request().url.host == "api.tavily.com") body else
                """<a class="result__a" href="https://example.org">Synthetic</a>""".toResponseBody()
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200)
                .message("fixture").body(response).build()
        }.build()
        val out = JSONObject(WebSearchNativeTool(http, tavilyKey = { "synthetic" })
            .execute(JSONObject().put("query", "synthetic public research")))
        assertEquals("duckduckgo", out.getString("source"))
        assertTrue("oversized response consumed ${source.served} bytes before rejection", source.served < 1_020_000L)
    }

    @Test fun boundedSearchRetainsTheDeclaredCharacterEncoding() = runBlocking {
        val html = """<a class="result__a" href="https://example.org">Café français</a>"""
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200)
                .message("fixture").body(html.toByteArray(Charsets.ISO_8859_1)
                    .toResponseBody("text/html; charset=ISO-8859-1".toMediaType())).build()
        }.build()
        val output = JSONObject(WebSearchNativeTool(http, tavilyKey = { "" })
            .execute(JSONObject().put("query", "café")))
        assertEquals("Café français", output.getJSONArray("results").getJSONObject(0).getString("title"))
    }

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

    @Test fun aTransientSearchFailureRetriesTheSameProviderAndQueryExactlyOnce() = runBlocking {
        val requests = mutableListOf<String>()
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            requests.add(request.url.toString())
            val code = if (requests.size == 1) 503 else 200
            val body = if (code == 503) "unavailable" else
                """<a class="result__a" href="https://example.org">Example result</a>"""
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(code).message("mock").body(body.toResponseBody()).build()
        }.build()
        val tool = WebSearchNativeTool(http, tavilyKey = { "" })
        val output = JSONObject(tool.execute(JSONObject().put("query", "one fixed query")))
        assertEquals("duckduckgo", output.getString("source"))
        assertEquals(1, output.getJSONArray("results").length())
        assertEquals(2, requests.size)
        assertEquals(requests[0], requests[1])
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
        // EAG-002: a search that did not run is an explicit failure the engines recognise, not an empty success.
        assertEquals(false, output.get("ok"))
        assertEquals("SEARCH_UNAVAILABLE", output.getJSONObject("error").getString("code"))
        assertFalse(ReturnedToolResult.record("s", "web_search", output.toString()).success)
    }

    @Test fun anInvalidQueryIsAnExplicitFailure() = runBlocking {
        val output = JSONObject(WebSearchNativeTool(client { 200 to "{}" }).execute(JSONObject().put("query", "x")))
        assertEquals("INVALID_QUERY", output.getJSONObject("error").getString("code"))
        assertFalse(ReturnedToolResult.record("s", "web_search", output.toString()).success)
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

    /** 26 Dec 2026: the Exa key field in Settings promised a search that no code ever made. */
    @Test fun theSavedExaKeyIsReallyUsed() = runBlocking {
        val hosts = mutableListOf<String>()
        val exa = """{"results":[{"title":"Port","url":"https://port.example/a","text":"Containers grew."},
            {"url":"http://plain.example"}]}"""
        val http = client { host -> hosts.add(host); 200 to exa }
        val tool = WebSearchNativeTool(http, tavilyKey = { "" }, exaKey = { "exa-key" })
        val output = JSONObject(tool.execute(JSONObject().put("query", "port containers")))
        assertEquals("exa", output.getString("source"))
        assertEquals(listOf("api.exa.ai"), hosts)
        assertEquals(1, output.getJSONArray("results").length())
        assertTrue(!output.toString().contains("exa-key"))
    }

    @Test fun aFailedExaCallFallsBackAndNoKeyNeverCallsIt() = runBlocking {
        val hosts = mutableListOf<String>()
        val wiki = """{"query":{"search":[{"title":"Lyon","pageid":7,"snippet":"Ville"}]}}"""
        fun tool(key: String) = WebSearchNativeTool(client { host -> hosts.add(host)
            if (host == "api.exa.ai") 401 to "no" else 200 to wiki
        }, tavilyKey = { "" }, exaKey = { key })
        val fallen = JSONObject(tool("bad").execute(JSONObject().put("query", "Lyon")))
        assertEquals("wikipedia", fallen.getString("source"))
        hosts.clear()
        tool(" ").execute(JSONObject().put("query", "Lyon"))
        assertTrue(hosts.none { it == "api.exa.ai" })
    }

    @Test fun noKeyMeansTavilyIsNeverCalled() = runBlocking {
        val hosts = mutableListOf<String>()
        val tool = WebSearchNativeTool(client { host -> hosts.add(host); 503 to "down" }, tavilyKey = { " " })
        tool.execute(JSONObject().put("query", "Lyon"))
        assertTrue(hosts.none { it == "api.tavily.com" })
    }
    @Test fun auditDoesNotReachAnUnmeteredSearchTransport() = runBlocking {
        var requests = 0
        val session = org.ecangi.agent.iaaa.selfcheck.SelfCheckBoundary.Session()
        val client = client { requests++; 200 to "{}" }
        val tool = WebSearchNativeTool(client) { "only-a-test-fixture" }
        val result = kotlinx.coroutines.withContext(session) { tool.execute(JSONObject().put("query",
            "fixture question")) }
        assertTrue(result.contains("SELFCHECK_EFFECT_BLOCKED"))
        assertEquals(0, requests)
    }

    @Test fun aSearchMayBeKeptToOneSiteAndToNewPagesInEveryService() = runBlocking {
        fun asked(key: String): Pair<String, JSONObject?> {
            var url = ""
            var body: JSONObject? = null
            val http = OkHttpClient.Builder().addInterceptor { chain ->
                url = java.net.URLDecoder.decode(chain.request().url.toString(), "UTF-8")
                body = chain.request().body?.let { b -> okio.Buffer().also(b::writeTo).readUtf8() }?.let(::JSONObject)
                Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("fixture")
                    .body((if (key.isEmpty())
                    """<a class="result__a" href="https://stat.example/a">A</a>""" else
                    """{"results":[{"title":"A","url":"https://stat.example/a","text":"t"}]}""").toResponseBody()).build()
            }.build()
            val tool = WebSearchNativeTool(http, tavilyKey = { if (key == "tavily") "k" else "" }, exaKey =
                { if (key == "exa") "k" else "" })
            val out = runBlocking { tool.execute(JSONObject().put("query", "trade figures").put("site", "stat.example")
                .put("since", "2026-05-01")) }
            assertEquals(1, JSONObject(out).getJSONArray("results").length())
            return url to body
        }
        asked("tavily").second!!.let { assertEquals("stat.example 2026-05-01", it.getJSONArray("include_domains")
            .getString(0) + " " + it.getString("start_date")) }
        asked("exa").second!!.let { assertEquals("stat.example 2026-05-01T00:00:00.000Z", it.getJSONArray(
            "includeDomains").getString(0) + " " + it.getString("startPublishedDate")) }
        asked("").first.let { assertTrue(it, "trade figures site:stat.example" in it && "df=2026-05-01.." in it) }
    }

    @Test fun aNarrowSearchThatFindsNothingSaysSoInsteadOfAnotherSource() = runBlocking {
        val output = JSONObject(WebSearchNativeTool(client { 200 to "<html></html>" }, tavilyKey = { "" })
            .execute(JSONObject().put("query", "trade").put("since", "2026-05-01")))
        assertEquals(0, output.getJSONArray("results").length())
        assertTrue("search again without them" in output.getString("note"))
        val unknown = JSONObject(WebSearchNativeTool(client { 200 to "" }).execute(JSONObject().put("query", "trade")
            .put("where", "x")))
        assertEquals("INVALID_QUERY", unknown.getJSONObject("error").getString("code"))
    }
}
