package org.ecangi.agent.web

import android.content.Context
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
        val DEFAULT_HOSTS = listOf("https://searx.be", "https://search.ononoki.org")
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

    /** Fixed candidate order: owner's HTTPS host first, then public inventory hosts. */
    private suspend fun searchWithFailover(query: String): JSONObject {
        val errors = JSONArray()
        for (host in endpointConfig.candidates()) {
            try {
                val search = searchSearxng(host, query)
                if ((search.optJSONArray("results")?.length() ?: 0) > 0)
                    return search.put("instance", host)
                errors.put(JSONObject().put("host", host).put("reason", "NO_RESULTS"))
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                val http = Regex("SearXNG HTTP (\\d{3})").find(e.message.orEmpty())
                    ?.groupValues?.getOrNull(1)?.toIntOrNull()
                errors.put(JSONObject().put("host", host).put("reason",
                    if (http != null) "HTTP $http" else e.javaClass.simpleName))
                // 429 is a rate-limit signal, not permission to evade throttling.
                if (http == 429) break
            }
        }
        val alternate = JSONObject(publicSearch.execute(JSONObject().put("query", query)))
        alternate.put("searxngFailures", errors)
        return alternate.put("note", "SearXNG unavailable or JSON API not allowed; " +
            "independent keyless search used. No CAPTCHA or rate limits were bypassed.")
    }

    private fun searchSearxng(base: String, query: String): JSONObject {
        require(SearxngConfiguration.isSafeEndpoint(base))
        val url = base + "/search?q=" + URLEncoder.encode(query, "UTF-8") +
            "&format=json&categories=general"
        val request = Request.Builder().url(url)
            .header("Accept", "application/json")
            .header("User-Agent", "IgnacioLocal/1.0")
            .get().build()
        client.newCall(request).execute().use { response ->
            check(response.isSuccessful) { "SearXNG HTTP " + response.code }
            require(response.header("Content-Type").orEmpty()
                .lowercase().contains("json")) { "SearXNG did not return JSON" }
            val data = response.body?.byteStream()?.use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(8192)
                while (out.size() < 200_000) {
                    val length = input.read(buf, 0, minOf(buf.size, 200_000 - out.size()))
                    if (length < 0) break
                    out.write(buf, 0, length)
                }
                out.toByteArray().toString(Charsets.UTF_8)
            } ?: error("SearXNG response empty")
            val json = JSONObject(data)
            val sourceRows = json.optJSONArray("results") ?: JSONArray()
            val hits = JSONArray()
            for (i in 0 until minOf(sourceRows.length(), 8)) {
                val item = sourceRows.optJSONObject(i) ?: continue
                val urlValue = item.optString("url")
                if (!urlValue.startsWith("https://")) continue
                hits.put(JSONObject()
                    .put("url", urlValue.take(1800))
                    .put("title", item.optString("title").take(250)))
            }
            return JSONObject().put("source", "searxng")
                .put("results", hits)
        }
    }
}
