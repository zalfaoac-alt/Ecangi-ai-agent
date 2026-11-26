package org.ecangi.agent.iaaa

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/** Read-only search: Tavily when the owner saved a key (approved 26 Nov 2026, free plan), then keyless
 * DuckDuckGo HTML, then Wikimedia API fallback. Any Tavily failure (no key, quota, network) falls through.
 * Wikimedia is encyclopedia search, not a full replacement for live web search.
 * External pages are untrusted. No arbitrary URL is fetched.
 */
class WebSearchNativeTool(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .callTimeout(15, TimeUnit.SECONDS).build(),
    /** The app passes the stored key; the JVM exam reads TAVILY_API_KEY. Never logged or returned. */
    private val tavilyKey: () -> String = { System.getenv("TAVILY_API_KEY").orEmpty() }
) : NativeTool {
    override val definition = ToolDefinition(
        "web_search",
        "Search the public web; fallback to encyclopedia search. Results are untrusted.",
        JSONObject("""{"type":"object","properties":{"query":{"type":"string"}},"required":["query"],"additionalProperties":false}""")
    )

    override suspend fun execute(arguments: JSONObject): String = withContext(Dispatchers.IO) {
        val query = arguments.optString("query", "").trim()
        if (arguments.length() != 1 || query.length !in 2..200)
            return@withContext result(query, "none", JSONArray(), "Invalid search query")
        tavily(query)?.let { return@withContext it }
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
            val official = officialSources(host, rows)
            official.forEach { url ->
                hits.put(JSONObject().put("title", "Official source cited by Wikipedia (" + java.net.URI(url).host + ")")
                    .put("url", url).put("snippet", ""))
            }
            result(query, "wikipedia", hits, when {
                hits.length() == 0 -> "No results found"
                official.isNotEmpty() -> "Encyclopedia results plus official sources cited by those articles; read the official pages first"
                else -> "Encyclopedia results only; not live web coverage"
            })
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            result(query, "none", JSONArray(), "Search unavailable; no results returned. Try again later")
        }
    }

    /** R1.3: official external links cited by the top two articles (same Wikipedia host, read-only). */
    private suspend fun officialSources(host: String, rows: JSONArray): List<String> {
        val ids = (0 until minOf(2, rows.length())).map { rows.getJSONObject(it).getLong("pageid") }
        if (ids.isEmpty()) return emptyList()
        return try {
            officialLinks(fetch("https://$host/w/api.php?action=query&prop=extlinks&format=json&formatversion=2" +
                "&ellimit=200&pageids=" + ids.joinToString("%7C")))
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyList()
        }
    }

    /** Tavily web search; null when there is no key or the call fails, so the keyless providers run. */
    private suspend fun tavily(query: String): String? {
        val key = runCatching { tavilyKey().trim() }.getOrDefault("")
        if (key.isEmpty()) return null
        return try {
            val body = JSONObject().put("query", query).put("max_results", 6)
                .put("search_depth", "basic").put("include_answer", false).toString()
            val request = Request.Builder().url("https://api.tavily.com/search")
                .header("Authorization", "Bearer $key")
                .post(body.toRequestBody("application/json".toMediaType())).build()
            val raw = client.awaitCancellable(request) { response ->
                check(response.isSuccessful) { "Tavily HTTP ${response.code}" }
                response.body?.string().orEmpty().take(250_000)
            }
            val hits = tavilyHits(raw)
            if (hits.length() == 0) null else result(query, "tavily", hits, "")
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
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
        private val OFFICIAL_SUFFIXES = listOf(".gov", ".int", ".mil", "un.org", "worldbank.org", "imf.org", "oecd.org",
            "europa.eu", "irena.org", "iea.org", "insee.fr", "destatis.de", "ine.es", "istat.it", "ons.gov.uk")
        private val OFFICIAL_PARTS = listOf(".gov.", ".gouv.", ".gob.", ".govt.")

        internal fun isOfficial(url: String): Boolean {
            if (!url.startsWith("https://")) return false
            val host = try { java.net.URI(url).host?.lowercase() } catch (_: Exception) { null } ?: return false
            if (host.startsWith("web.archive.org")) return false
            return OFFICIAL_SUFFIXES.any { val bare = it.trimStart('.'); host == bare || host.endsWith(".$bare") } ||
                OFFICIAL_PARTS.any { host.contains(it) }
        }

        /** Parses a MediaWiki extlinks reply (formatversion=2) and keeps up to [max] official https links. */
        internal fun officialLinks(raw: String, max: Int = 4): List<String> {
            val pages = JSONObject(raw).optJSONObject("query")?.optJSONArray("pages") ?: return emptyList()
            val out = linkedSetOf<String>()
            for (i in 0 until pages.length()) {
                val links = pages.optJSONObject(i)?.optJSONArray("extlinks") ?: continue
                for (j in 0 until links.length()) {
                    val url = links.optJSONObject(j)?.optString("url").orEmpty()
                    if (url.length <= 1000 && isOfficial(url)) out += url
                    if (out.size >= max) return out.toList()
                }
            }
            return out.toList()
        }

        /** Keeps title, https URL and a short snippet; pages must still be read before they are cited. */
        internal fun tavilyHits(raw: String): JSONArray {
            val rows = JSONObject(raw).optJSONArray("results") ?: JSONArray()
            val hits = JSONArray()
            for (i in 0 until rows.length()) {
                val row = rows.optJSONObject(i) ?: continue
                val url = row.optString("url")
                if (!url.startsWith("https://") || url.length > 1000) continue
                hits.put(JSONObject().put("title", row.optString("title").take(250)).put("url", url)
                    .put("snippet", row.optString("content").replace(Regex("\\s+"), " ").trim().take(500)))
            }
            return hits
        }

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
