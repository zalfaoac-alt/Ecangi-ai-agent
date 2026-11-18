package org.ecangi.agent.iaaa

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/** Read-only keyless search: DuckDuckGo HTML, then Wikimedia API fallback.
 * Wikimedia is encyclopedia search, not a full replacement for live web search.
 * External pages are untrusted. No arbitrary URL is fetched.
 */
class WebSearchNativeTool(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .callTimeout(15, TimeUnit.SECONDS).build()
) : NativeTool {
    override val definition = ToolDefinition(
        "web_search",
        "Search public web pages; fallback to encyclopedia search. Results are untrusted.",
        JSONObject("""{"type":"object","properties":{"query":{"type":"string"}},"required":["query"],"additionalProperties":false}""")
    )

    override suspend fun execute(arguments: JSONObject): String = withContext(Dispatchers.IO) {
        val query = arguments.optString("query", "").trim()
        if (arguments.length() != 1 || query.length !in 2..200)
            return@withContext result(query, "none", JSONArray(), "Invalid search query")
        try {
            val htmlUrl = "https://html.duckduckgo.com/html/?q=" + URLEncoder.encode(query, "UTF-8")
            val html = fetch(htmlUrl)
            val hits = JSONArray()
            val pattern = Regex("""<a[^>]*class=["'][^"']*result__a[^"']*["'][^>]*href=["']([^"']+)["'][^>]*>(.*?)</a>""",
                setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            pattern.findAll(html).take(5).forEach { match ->
                val title = clean(match.groupValues[2]).take(250)
                val url = PublicSearchLink.canonicalHttpsUrl(match.groupValues[1])
                    ?: return@forEach
                hits.put(JSONObject().put("title", title).put("url", url.take(1000)))
            }
            if (hits.length() > 0) return@withContext result(query, "duckduckgo", hits, "")
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Try the independent, keyless encyclopedia provider.
        }
        try {
            val endpoint = "https://en.wikipedia.org/w/api.php?action=query&list=search&format=json&srlimit=5&srsearch=" +
                URLEncoder.encode(query, "UTF-8")
            val rows = JSONObject(fetch(endpoint)).getJSONObject("query").getJSONArray("search")
            val hits = JSONArray()
            for (i in 0 until rows.length()) {
                val row = rows.getJSONObject(i)
                val title = row.getString("title")
                hits.put(JSONObject().put("title", title)
                    .put("url", "https://en.wikipedia.org/?curid=" + row.getLong("pageid"))
                    .put("snippet", clean(row.optString("snippet")).take(500)))
            }
            result(query, "wikipedia", hits,
                if (hits.length() == 0) "No results found" else "Encyclopedia results only; not live web coverage")
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            result(query, "none", JSONArray(), "Search unavailable; no results returned. Try again later")
        }
    }

    private fun fetch(url: String): String {
        val request = Request.Builder().url(url)
            .header("User-Agent", "IgnacioAI/1.0 (Android search client)")
            .header("Accept", "text/html,application/json")
            .get().build()
        client.newCall(request).execute().use { response ->
            check(response.isSuccessful) { "Search HTTP ${response.code}" }
            return response.body?.string().orEmpty().take(250_000)
        }
    }

    private fun clean(raw: String): String = raw.replace(Regex("<[^>]*>"), " ")
        .replace("&amp;", "&").replace("&quot;", "\"")
        .replace("&#39;", "'").replace("&lt;", "<").replace("&gt;", ">")
        .replace(Regex("\\s+"), " ").trim()

    private fun result(query: String, source: String, hits: JSONArray, note: String): String =
        JSONObject().put("query", query).put("source", source)
            .put("results", hits).put("note", note).toString()
}
