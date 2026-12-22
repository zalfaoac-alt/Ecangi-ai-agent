package org.ecangi.agent.iaaa.overnight

import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.ecangi.agent.iaaa.WebSearchNativeTool
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OvernightSearchScopeTest {
    @Test fun keylessSearchUsesFreePublicRouteAndNeverTavily() = runBlocking {
        val hosts = mutableListOf<String>()
        val fake = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            hosts.add(request.url.host)
            assertEquals("html.duckduckgo.com", request.url.host)
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(HTTP_OK).message("OK")
                .body("""<a class="result__a" href="https://example.org/page">A public source</a>"""
                    .toResponseBody("text/html".toMediaType())).build()
        }.build()
        val result = JSONObject(WebSearchNativeTool(fake, tavilyKey = { "" })
            .execute(JSONObject().put("query", "public source")))
        assertTrue(result.getJSONArray("results").length() > 0)
        assertEquals(listOf("html.duckduckgo.com"), hosts)
    }
    private companion object { const val HTTP_OK = 200 }
}
