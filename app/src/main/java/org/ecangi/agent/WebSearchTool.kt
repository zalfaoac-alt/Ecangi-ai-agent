package org.ecangi.agent

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import org.json.JSONArray
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

class SearXNGProvider(private val client: OkHttpClient) {
    private val instances = listOf(
        "https://searx.be",
        "https://searx.tiekoetter.com",
        "https://search.bus-hit.me"
    )
    fun search(query: String): String {
        val failures = mutableListOf<String>()
        for (instance in instances) {
            try {
                val url = instance + "/search?q=" + URLEncoder.encode(query, "UTF-8") + "&format=json"
                val request = Request.Builder()
                    .url(url)
                    .header("Accept", "application/json")
                    .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64)")
                    .get().build()
                client.newCall(request).execute().use { response ->
                    check(response.isSuccessful) { "HTTP ${response.code}" }
                    val bodyString = response.body?.string().orEmpty()
                    val jsonObject = JSONObject(bodyString)
                    val items = jsonObject.optJSONArray("results") ?: JSONArray()
                    if (items.length() == 0) throw IllegalStateException("No results found")
                    return (0 until minOf(5, items.length())).joinToString("\n") { index ->
                        val item = items.getJSONObject(index)
                        "${index + 1}. ${item.optString("title")}\n${item.optString("url")}\n${item.optString("content").take(1000)}"
                    }
                }
            } catch (e: Exception) {
                failures.add(instance.substringAfter("https://") + ": " + e.javaClass.simpleName)
            }
        }
        throw IllegalStateException("SearXNG instances unavailable: " + failures.joinToString("; "))
    }
}

class WebSearchTool(private val apiKey: String, private val context: android.content.Context? = null) : LocalAgentTool {
    override val name = "web_search"
    override val description = "Search the public web using enabled SearXNG, otherwise Tavily or DuckDuckGo. JSON input: {query:string}."
    private val client = OkHttpClient.Builder().callTimeout(20, TimeUnit.SECONDS).build()
    override suspend fun run(input: String): String = withContext(Dispatchers.IO) {
        context?.let { EngineControls(it).checkNetwork() }
        
        val query = JSONObject(input).getString("query").trim()
        require(query.length in 2..500) { "Invalid search query" }
        val useSearx = context?.let { ProviderSettings(it).unrestrictedSearch() } == true
        if (useSearx) {
            val searx = runCatching { SearXNGProvider(client).search(query) }
            if (searx.isSuccess) return@withContext searx.getOrThrow()
            android.util.Log.w("IgnacioSearch", "SearXNG instances unavailable; using fallback: " +
                searx.exceptionOrNull()?.javaClass?.simpleName)
        }
        if (apiKey.isNotBlank() && apiKey != "ضع_المفتاح_هنا") {
            val tavily = runCatching {
                val payload = JSONObject().put("api_key", apiKey).put("query", query).put("max_results", 3)
                val request = Request.Builder().url("https://api.tavily.com/search")
                    .post(payload.toString().toRequestBody("application/json".toMediaType())).build()
                client.newCall(request).execute().use { response ->
                    check(response.isSuccessful) { "Tavily HTTP ${response.code}" }
                    val results = JSONObject(response.body?.string().orEmpty()).getJSONArray("results")
                    check(results.length() > 0) { "Empty Tavily results" }
                    (0 until minOf(3, results.length())).joinToString("\n") { index ->
                        val item = results.getJSONObject(index)
                        "${index + 1}. ${item.optString("title")}\n${item.optString("url")}\n${item.optString("content").take(1000)}"
                    }
                }
            }
            if (tavily.isSuccess) return@withContext tavily.getOrThrow()
            android.util.Log.w("IgnacioSearch", "Tavily unavailable; trying last-resort search: " +
                tavily.exceptionOrNull()?.javaClass?.simpleName)
        }
        val url = "https://html.duckduckgo.com/html/?q=" + URLEncoder.encode(query, "UTF-8")
        val request = Request.Builder().url(url).header("User-Agent", "Mozilla/5.0").get().build()
        client.newCall(request).execute().use { response ->
            check(response.isSuccessful) { "DuckDuckGo HTTP ${response.code}" }
            val html = response.body?.string().orEmpty()
            check(!html.contains("captcha", ignoreCase = true)) { "DuckDuckGo CAPTCHA: search unavailable" }
            html.replace(Regex("(?s)<[^>]*>"), " ").replace(Regex("\\s+"), " ").take(4500)
        }
    }
}
