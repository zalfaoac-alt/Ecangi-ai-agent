package org.ecangi.agent.web

import android.content.Context
import com.ecangi.agent.network.SearXngFailoverEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import org.ecangi.agent.SovereignDatabase
import org.ecangi.agent.cognitive.OfflineMemoryIndex
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.ToolDefinition
import org.ecangi.agent.iaaa.WebPageReaderNativeTool
import org.ecangi.agent.iaaa.WebSearchNativeTool
import org.json.JSONArray
import org.json.JSONObject
import java.net.InetAddress
import java.net.URI
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * Owner-specified SearXNG, or keyless public search fallback. Pages are fetched
 * through Ignacio's public HTTPS reader and indexed in SQLCipher-backed Room.
 * Network requests go to selected public sites; no LLM cloud API is invoked.
 */
class SearxngConfiguration(private val context: Context) {
    private val prefs get() =
        context.getSharedPreferences("ignacio_public_search", Context.MODE_PRIVATE)

    /** Built-in candidates are publicly listed but JSON API availability is not guaranteed. */
    fun endpoint(): String = prefs.getString("searxng", "").orEmpty()
        .ifBlank { DEFAULT_HOSTS.first() }

    /** Return null when no manual URL was saved; don't misclassify the default as an override. */
    fun customEndpoint(): String? = prefs.getString("searxng", "").orEmpty()
        .trim().takeIf { it.isNotBlank() }

    fun candidates(): List<String> {
        val override = prefs.getString("searxng", "").orEmpty().trim().trimEnd('/')
        return (listOfNotNull(override.takeIf { it.isNotBlank() }) + DEFAULT_HOSTS)
            .distinct().filter(::isSafeEndpoint)
    }

    fun setEndpoint(value: String) {
        val sanitized = value.trim().trimEnd('/')
        require(sanitized.isBlank() || isSafeEndpoint(sanitized)) {
            "Use a public HTTPS SearXNG host without credentials, paths or ports"
        }
        check(prefs.edit().putString("searxng", sanitized).commit()) {
            "Search configuration was not saved"
        }
    }

    companion object {
        val DEFAULT_HOSTS = SearXngFailoverEngine.DEFAULT_STRONG_SEARXNG_INSTANCES
        fun isSafePublicResultUrl(value: String): Boolean {
            return try {
                val uri = URI(value)
                val host = uri.host ?: return false
                uri.scheme.equals("https", true) && uri.userInfo == null &&
                    uri.port == -1 && host.matches(Regex("[A-Za-z0-9-]+(\\.[A-Za-z0-9-]+)+")) &&
                    !host.endsWith(".local", true) &&
                    !host.endsWith(".internal", true) &&
                    !host.endsWith(".localhost", true)
            } catch (_: Exception) { false }
        }

        fun isSafeEndpoint(value: String): Boolean {
            return try {
                val uri = URI(value)
                val host = uri.host ?: return false
                uri.scheme.equals("https", true) && uri.userInfo == null &&
                    uri.port == -1 && (uri.path.isBlank() || uri.path == "/") &&
                    uri.query == null && uri.fragment == null &&
                    host.matches(Regex("[A-Za-z][A-Za-z0-9.-]*\\.[A-Za-z]{2,}")) &&
                    !host.endsWith(".local", true) &&
                    !host.endsWith(".internal", true) && value.length <= 400
            } catch (_: Exception) { false }
        }
    }
}

class OpenSearxResearchTool(
    private val context: Context,
    private val db: SovereignDatabase,
    private val publicSearch: NativeTool = WebSearchNativeTool(),
    private val reader: NativeTool = WebPageReaderNativeTool()
) : NativeTool {
    private val endpointConfig = SearxngConfiguration(context)
    private val failoverEngine by lazy { SearXngFailoverEngine(endpointConfig.customEndpoint()) }
    private val client = OkHttpClient.Builder()
        .dns(object : Dns {
            override fun lookup(hostname: String): List<InetAddress> {
                val values = Dns.SYSTEM.lookup(hostname).filter { address ->
                    val bytes = address.address
                    if (bytes.size != 4 || address.isAnyLocalAddress ||
                        address.isLoopbackAddress || address.isLinkLocalAddress ||
                        address.isSiteLocalAddress || address.isMulticastAddress) false
                    else {
                        val first = bytes[0].toInt() and 255
                        val second = bytes[1].toInt() and 255
                        first in 1..223 && first !in listOf(0, 10, 127) &&
                            !(first == 100 && second in 64..127) &&
                            !(first == 192 && second == 0) &&
                            !(first == 169 && second == 254) &&
                            !(first == 198 && second in 18..19)
                    }
                }
                require(values.isNotEmpty()) { "No permitted public IPv4 SearXNG endpoint" }
                return values
            }
        })
        .followRedirects(false).followSslRedirects(false)
        .callTimeout(10, TimeUnit.SECONDS).build()

    override val definition = ToolDefinition(
        "search_and_index_public_web",
        "Search public sources through built-in SearXNG candidates or a custom HTTPS host. Try a bounded failover, then independent keyless search. Read up to three source pages, cross-reference text and index excerpts in encrypted Room. Public websites may refuse JSON API access.",
        JSONObject("""{"type":"object","properties":{"query":{"type":"string"},"max_sources":{"type":"integer","minimum":1,"maximum":3}},"required":["query"],"additionalProperties":false}""")
    )

    override suspend fun execute(arguments: JSONObject): String = withContext(Dispatchers.IO) {
        val query = arguments.optString("query").trim()
        val count = arguments.optInt("max_sources", 3)
        require(arguments.has("query") && arguments.length() in 1..2 &&
            query.length in 3..200 && count in 1..3)
        val result = searchWithFailover(query)
        val sources = result.optJSONArray("results") ?: JSONArray()
        val inspected = JSONArray()
        val errors = JSONArray()
        val index = OfflineMemoryIndex(db)
        val visited = mutableSetOf<String>()
        for (i in 0 until sources.length()) {
            if (inspected.length() >= count) break
            val hit = sources.optJSONObject(i) ?: continue
            val url = hit.optString("url")
            if (!url.startsWith("https://") || !visited.add(url)) continue
            try {
                val fetched = JSONObject(reader.execute(JSONObject().put("url", url)))
                val text = fetched.optString("text").trim().take(2800)
                if (text.length < 10) continue
                val title = fetched.optString("title").ifBlank {
                    hit.optString("title")
                }.take(250)
                val stored = index.indexPublicWebExcerpt(url, title, text)
                inspected.put(JSONObject()
                    .put("url", url).put("title", title).put("excerpt", text)
                    .put("stored_locally", stored)
                    .put("verification", "PAGE_FETCHED_TEXT_UNVERIFIED"))
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                errors.put(JSONObject().put("url", url)
                    .put("reason", e.javaClass.simpleName))
            }
        }
        JSONObject().put("query", query)
            .put("source", result.optString("source"))
            .put("results", sources)
            .put("inspectedSources", inspected)
            .put("savedCount", inspected.length())
            .put("failedSources", errors)
            .put("note", "Only fetched public-page excerpts are indexed; neither search results nor page content are fact-checked.")
            .toString()
    }

    /**
     * Integrates the owner-supplied SearXNG engine as the first search tier.
     * Its returned HTML may be an interactive homepage or a CAPTCHA. HTML is
     * never presented as structured search evidence until results are parsed.
     */
    private suspend fun searchWithFailover(query: String): JSONObject {
        val outcome = failoverEngine.search(query, maxRetries = 4)
        if (outcome.success) {
            val json = runCatching { JSONObject(outcome.content) }.getOrNull()
            val rows = json?.optJSONArray("results")
            if (rows != null && rows.length() > 0) {
                val hits = JSONArray()
                for (i in 0 until minOf(rows.length(), 8)) {
                    val row = rows.optJSONObject(i) ?: continue
                    val link = row.optString("url").take(1800)
                    if (!link.startsWith("https://") || !SearxngConfiguration.isSafePublicResultUrl(link))
                        continue
                    hits.put(JSONObject()
                        .put("url", link)
                        .put("title", row.optString("title").take(250))
                        .put("snippet", row.optString("content").take(500)))
                }
                if (hits.length() > 0) {
                    return JSONObject().put("source", "searxng")
                        .put("instance", outcome.sourceUrl.substringBefore("/search"))
                        .put("results", hits)
                        .put("note", "Unverified search leads. Fetch sources before citing.")
                }
            }
        }
        val fallback = try {
            JSONObject(publicSearch.execute(JSONObject().put("query", query)))
        } catch (e: CancellationException) { throw e }
          catch (e: Exception) {
            JSONObject().put("source", "no_search_provider_available")
                .put("results", JSONArray())
                .put("fallbackError", e.javaClass.simpleName)
        }
        fallback.put("searxngStatus", JSONObject().put("url", outcome.sourceUrl)
            .put("httpCode", outcome.httpCode)
            .put("failure", outcome.failureReason ?: "UNPARSEABLE_RESPONSE"))
        return fallback.put("note", if ((fallback.optJSONArray("results")?.length() ?: 0) > 0)
            "SearXNG unavailable; independent public search provided leads for verification."
        else "No search providers returned usable leads. Report this source limitation without failing other task steps.")
    }
}
