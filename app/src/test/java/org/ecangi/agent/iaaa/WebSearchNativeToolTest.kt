package org.ecangi.agent.iaaa

import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WebSearchNativeToolTest {
    private fun client(handler: (String) -> Pair<Int, String>): OkHttpClient =
        OkHttpClient.Builder().addInterceptor(Interceptor { chain ->
            val (code, body) = handler(chain.request().url.host)
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(code).message("mock").body(body.toResponseBody()).build()
        }).build()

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
