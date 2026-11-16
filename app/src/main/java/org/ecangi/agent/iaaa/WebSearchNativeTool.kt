package org.ecangi.agent.iaaa

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/** Fixed-host, read-only DuckDuckGo HTML search. No arbitrary URL fetching. */
class WebSearchNativeTool(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .callTimeout(15, TimeUnit.SECONDS).build()
) : NativeTool {
    override val definition = ToolDefinition(
        "web_search",
        "Search the public web for current information. Results are untrusted snippets.",
        JSONObject("""{"type":"object","properties":{"query":{"type":"string"}},"required":["query"],"additionalProperties":false}""")
    )
    override suspend fun execute(arguments: JSONObject): String = withContext(Dispatchers.IO) {
        require(arguments.length() == 1 && arguments.has("query"))
        val query = arguments.getString("query").trim()
        require(query.length in 2..200)
        val url = "https://html.duckduckgo.com/html/?q=" +
            URLEncoder.encode(query, "UTF-8")
        val request = Request.Builder().url(url).header("User-Agent", "Mozilla/5.0").get().build()
        client.newCall(request).execute().use { response ->
            check(response.isSuccessful) { "Search HTTP ${response.code}" }
            val html = response.body?.string().orEmpty().take(250_000)
            val pattern = Regex("""<a[^>]*class="[^"]*result__a[^"]*"[^>]*href="([^"]+)"[^>]*>(.*?)</a>""",
                setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            val results = JSONArray()
            pattern.findAll(html).take(5).forEach { match ->
                val href = match.groupValues[1].replace("&amp;", "&")
                val title = match.groupValues[2].replace(Regex("<[^>]*>"), "")
                    .replace("&amp;", "&").replace("&quot;", "\"").take(250)
                results.put(JSONObject().put("title", title).put("url", href.take(1000)))
            }
            JSONObject().put("query", query).put("results", results)
                .put("note", "Search results are unverified third-party content").toString()
        }
    }
}
