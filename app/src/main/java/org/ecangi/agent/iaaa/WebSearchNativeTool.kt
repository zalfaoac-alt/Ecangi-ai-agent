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
            pattern.findAll(html).mapNotNull { match ->
                val url = resultUrl(match.groupValues[1]) ?: return@mapNotNull null
                clean(match.groupValues[2]).take(250) to url
            }.take(5).forEach { (title, url) ->
                hits.put(JSONObject().put("title", title).put("url", url.take(1000)))
            }
            if (hits.length() > 0) return@withContext result(query, "duckduckgo", hits, "")
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Try the independent, keyless encyclopedia provider.
        }
        try {
            val host = wikipediaHost(query)
            val endpoint = "https://$host/w/api.php?action=query&list=search&format=json&srlimit=5&srsearch=" +
                URLEncoder.encode(query, "UTF-8")
            val rows = JSONObject(fetch(endpoint)).getJSONObject("query").getJSONArray("search")
            val hits = JSONArray()
            for (i in 0 until rows.length()) {
                val row = rows.getJSONObject(i)
                val title = row.getString("title")
                hits.put(JSONObject().put("title", title)
                    .put("url", "https://$host/?curid=" + row.getLong("pageid"))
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

    private suspend fun fetch(url: String): String {
        val request = Request.Builder().url(url)
            .header("User-Agent", "IgnacioAI/1.0 (Android search client)")
            .header("Accept", "text/html,application/json")
            .get().build()
        return client.awaitCancellable(request) { response ->
            check(response.isSuccessful) { "Search HTTP ${response.code}" }
            response.body?.string().orEmpty().take(250_000)
        }
    }

    companion object {
        internal fun wikipediaHost(query: String): String {
            if (query.any { it.isLetter() && Character.UnicodeScript.of(it.code) == Character.UnicodeScript.ARABIC })
                return "ar.wikipedia.org"
            val words = query.lowercase(java.util.Locale.ROOT).split(Regex("[^\\p{L}]+"))
            val french = setOf("quel", "quelle", "quels", "quelles", "combien", "est", "sont",
                "français", "française", "population", "habitants", "actuel", "actuelle", "président",
                "liban", "beyrouth", "année", "comparaison", "entre", "du", "des", "les")
            val distinctive = french - "population"
            return if (words.any { it in distinctive } || query.any { it in "àâçéèêëîïôùûüœÀÉÈÇ" })
                "fr.wikipedia.org" else "en.wikipedia.org"
        }

        /**
         * DuckDuckGo HTML results link through a redirect: //duckduckgo.com/l/?uddg=<encoded target>&rut=...
         * The real https target is decoded (split on & first, then decoded); ads (y.js) and anything that
         * is not a plain https page are dropped.
         */
        fun resultUrl(raw: String): String? {
            val href = raw.replace("&amp;", "&").trim()
            val target = if (href.contains("uddg=")) {
                val encoded = href.substringAfter("uddg=").substringBefore('&')
                try { java.net.URLDecoder.decode(encoded, "UTF-8") } catch (_: Exception) { return null }
            } else href
            if (!target.startsWith("https://")) return null
            val host = try { java.net.URI(target).host?.lowercase() } catch (_: Exception) { null } ?: return null
            if (host == "duckduckgo.com" || host.endsWith(".duckduckgo.com")) return null
            return target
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
