package org.ecangi.agent

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

class WebSearchTool(private val apiKey: String, private val context: android.content.Context? = null) : LocalAgentTool {
    override val name = "web_search"
    override val description = "Search the public web with Tavily. JSON input: {query:string}."
    private val client = OkHttpClient.Builder().callTimeout(20, TimeUnit.SECONDS).build()
    override suspend fun run(input: String): String = withContext(Dispatchers.IO) {
        context?.let { EngineControls(it).checkNetwork() }
        require(apiKey.isNotBlank() && apiKey != "ضع_المفتاح_هنا") { "Tavily API key not configured" }
        val query = JSONObject(input).getString("query").trim()
        require(query.length in 2..500) { "Invalid search query" }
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
