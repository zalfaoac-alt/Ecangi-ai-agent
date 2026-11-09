package org.ecangi.agent

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

class SearXNGProvider(private val client: OkHttpClient) {
    fun search(query: String): String {
        val url = "https://searx.be/search?q=" + URLEncoder.encode(query, "UTF-8") + "&format=json"
        return client.newCall(Request.Builder().url(url).header("Accept", "application/json").get().build())
            .execute().use { response ->
                check(response.isSuccessful) { "SearXNG HTTP ${response.code}" }
                val results = JSONObject(response.body?.string().orEmpty()).getJSONArray("results")
                check(results.length() > 0) { "No SearXNG results" }
                (0 until minOf(5, results.length())).joinToString("\\n") { index ->
                    val item = results.getJSONObject(index)
                    "${index + 1}. ${item.optString("title")}\\n${item.optString("url")}\\n${item.optString("content").take(1000)}"
                }
            }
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
        // SearXNG is the default; failure falls through to Tavily or DuckDuckGo.
        val searx = runCatching { SearXNGProvider(client).search(query) }
        if (searx.isSuccess) return@withContext searx.getOrThrow()
        android.util.Log.w("IgnacioSearch", "SearXNG unavailable; using fallback", searx.exceptionOrNull())
        if (apiKey.isBlank() || apiKey == "ضع_المفتاح_هنا") {
            val url = "https://html.duckduckgo.com/html/?q=" + URLEncoder.encode(query, "UTF-8")
            val request = Request.Builder().url(url).header("User-Agent", "Mozilla/5.0").get().build()
            return@withContext client.newCall(request).execute().use { response ->
                check(response.isSuccessful) { "Search HTTP ${response.code}" }
                response.body?.string().orEmpty().replace(Regex("(?s)<[^>]*>"), " ")
                    .replace(Regex("\\s+"), " ").take(4500)
            }
        }
        val payload = JSONObject().put("api_key", apiKey).put("query", query).put("max_results", 3)
        val request = Request.Builder().url("https://api.tavily.com/search")
            .post(payload.toString().toRequestBody("application/json".toMediaType())).build()
        client.newCall(request).execute().use { response ->
            check(response.isSuccessful) { "Tavily HTTP ${response.code}" }
            val results = JSONObject(response.body?.string().orEmpty()).getJSONArray("results")
            (0 until minOf(3, results.length())).joinToString("\n") { index ->
                val item = results.getJSONObject(index)
                "${index + 1}. ${item.optString("title")}\n${item.optString("url")}\n${item.optString("content").take(1000)}"
            }
        }
    }
}
