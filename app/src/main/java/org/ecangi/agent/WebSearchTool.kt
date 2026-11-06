package org.ecangi.agent

import org.json.JSONArray
import org.json.JSONObject
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit
import retrofit2.Retrofit
import retrofit2.converter.scalars.ScalarsConverterFactory
import retrofit2.http.Body
import retrofit2.http.Header
import retrofit2.http.Headers
import retrofit2.http.POST
import retrofit2.Call

/** Optional, read-only Tavily web search. Key is supplied from Android Keystore, never BuildConfig. */
interface TavilyService {
    @Headers("Content-Type: application/json")
    @POST("search")
    fun search(@Body body: String): Call<String>
}

class WebSearchTool(private val readKey: () -> String, private val onResearch: (String, String) -> Unit = { _, _ -> }) : LocalAgentTool {
    override val name = "web_search"
    override val description = "Search the public web with Tavily; returns short results with URLs."
    private val service = Retrofit.Builder()
        .client(OkHttpClient.Builder().connectTimeout(12, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).callTimeout(45, TimeUnit.SECONDS).build())
        .baseUrl("https://api.tavily.com/")
        .addConverterFactory(ScalarsConverterFactory.create())
        .build().create(TavilyService::class.java)

    override fun run(input: String): String {
        val args = JSONObject(input)
        require(args.length() == 1 && args.has("query")) { "Expected query only" }
        val query = args.getString("query").trim()
        require(query.length in 2..300) { "Search query must be 2-300 characters" }
        val key = readKey().trim()
        require(key.isNotBlank()) { "Tavily API key missing: add it in Settings" }
        val request = JSONObject()
            .put("api_key", key)
            .put("query", query)
            .put("search_depth", "basic")
            .put("max_results", 5)
            .put("include_answer", false)
        val response = service.search(request.toString()).execute()
        if (!response.isSuccessful) throw IllegalStateException("Tavily HTTP ${response.code()}")
        val results = JSONObject(response.body() ?: error("Empty search response"))
            .optJSONArray("results") ?: JSONArray()
        val safe = JSONArray()
        for (i in 0 until minOf(results.length(), 5)) {
            val item = results.optJSONObject(i) ?: continue
            safe.put(JSONObject()
                .put("title", item.optString("title").take(180))
                .put("url", item.optString("url").take(500))
                .put("snippet", item.optString("content").take(1200)))
        }
        val verifiedResult = safe.toString()
        onResearch(query, verifiedResult)
        return verifiedResult
    }
}
