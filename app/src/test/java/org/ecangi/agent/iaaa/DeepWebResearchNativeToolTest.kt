package org.ecangi.agent.iaaa

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class DeepWebResearchNativeToolTest {
    @Test fun decodeDdGRedirectToCanonicalHttps() {
        val link = "//duckduckgo.com/l/?uddg=https%3A%2F%2Fexample.com%2Fstudy%3Fa%3D1&rut=abc"
        assertEquals("https://example.com/study?a=1", PublicSearchLink.canonicalHttpsUrl(link))
        assertNull(PublicSearchLink.canonicalHttpsUrl("http://example.com/"))
        assertNull(PublicSearchLink.canonicalHttpsUrl("javascript:alert(1)"))
        assertNull(PublicSearchLink.canonicalHttpsUrl("//duckduckgo.com/l/?foo=bar"))
    }

    private fun fake(name: String, block: (JSONObject) -> String) = object : NativeTool {
        override val definition = ToolDefinition(name, "test",
            JSONObject("""{"type":"object","properties":{}}"""))
        override suspend fun execute(arguments: JSONObject) = block(arguments)
    }

    @Test fun realWorkflowIncludesOnlyFetchedSourcesAndExplicitErrors() = runBlocking {
        val search = fake("web_search") {
            JSONObject().put("source", "test_search").put("results", org.json.JSONArray()
                .put(JSONObject().put("title", "Source A").put("url", "https://example.com/a"))
                .put(JSONObject().put("title", "Source B").put("url", "https://example.org/b"))
                .put(JSONObject().put("title", "Untrusted").put("url", "http://insecure.test/path")))
                .toString()
        }
        val page = fake("read_web_page") {
            val url = it.getString("url")
            if (url.endsWith("/b")) error("HTTP error")
            JSONObject().put("title", "Fetched verified title")
                .put("text", "Visible page extract")
                .put("truncated", false).toString()
        }
        val result = JSONObject(DeepWebResearchNativeTool(search, page)
            .execute(JSONObject().put("query", "research subject").put("max_sources", 3)))
        assertEquals("PUBLIC_SOURCES_FETCHED", result.getString("status"))
        assertEquals(1, result.getInt("sourceCount"))
        assertEquals("https://example.com/a",
            result.getJSONArray("inspectedSources").getJSONObject(0).getString("url"))
        assertEquals("PAGE_FETCHED_EXTRACT_UNTRUSTED",
            result.getJSONArray("inspectedSources").getJSONObject(0).getString("verification"))
        assertEquals(1, result.getJSONArray("failedSources").length())
    }
}
