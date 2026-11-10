package org.ecangi.agent

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/** Evidence-first multi-source research. Sources are untrusted; no fabricated market figures. */
class DeepResearchTool(private val context: Context, private val tavilyKey: String) : LocalAgentTool {
    override val name = "deep_research"
    override val description = "Research academic, career or market topics. JSON: {\"query\":\"...\",\"domain\":\"general|academic|career|market\"}. Returns source excerpts and URLs, not invented conclusions."
    private val client = OkHttpClient.Builder().callTimeout(25, TimeUnit.SECONDS).build()
    override suspend fun run(input: String): String = withContext(Dispatchers.IO) {
        EngineControls(context).checkNetwork()
        val args = JSONObject(input)
        val query = args.getString("query").trim()
        require(query.length in 3..500)
        val domain = args.optString("domain", "general")
        require(domain in setOf("general", "academic", "career", "market"))
        if (tavilyKey.isBlank() || tavilyKey == "ضع_المفتاح_هنا") {
            val fallback = WebSearchTool("", context).run(JSONObject().put("query", query).toString())
            return@withContext JSONObject().put("query", query).put("domain", domain)
                .put("evidence", fallback).put("coverage", "limited: no Tavily key")
                .put("limitations", "Search snippets only; no verified market size or profitability").toString()
        }
        val payload = JSONObject().put("api_key", tavilyKey).put("query", query)
            .put("search_depth", "advanced").put("include_raw_content", true).put("max_results", 5)
        val request = Request.Builder().url("https://api.tavily.com/search")
            .post(payload.toString().toRequestBody("application/json".toMediaType())).build()
        val results = client.newCall(request).execute().use { response ->
            check(response.isSuccessful) { "Research HTTP ${response.code}" }
            JSONObject(response.body?.string().orEmpty()).getJSONArray("results")
        }
        val evidence = JSONArray()
        for (i in 0 until minOf(3, results.length())) {
            val result = results.getJSONObject(i)
            evidence.put(JSONObject().put("title", result.optString("title"))
                .put("url", result.optString("url"))
                .put("content", result.optString("raw_content")
                    .ifBlank { result.optString("content") }.take(9000)))
        }
        JSONObject().put("query", query).put("domain", domain).put("sources", evidence)
            .put("instructions", "Synthesize these excerpts into a structured Arabic report with inline URLs, source limitations and evidence gaps. Do not invent statistics or job availability.")
            .toString()
    }
}

/** Research templates; never claims live job APIs or quantified profitability without evidence. */
class CareerAndProjectTool(private val context: Context, private val tavilyKey: String) : LocalAgentTool {
    override val name = "career_project_research"
    override val description = "Research jobs or project feasibility. JSON: {\"mode\":\"jobs|project\",\"query\":\"...\",\"location\":\"...\"}."
    override suspend fun run(input: String): String {
        val args = JSONObject(input)
        val mode = args.getString("mode")
        require(mode in setOf("jobs", "project"))
        val query = args.getString("query").trim()
        require(query.length in 3..300)
        val location = args.optString("location").take(100)
        val search = if (mode == "jobs")
            "$query $location jobs vacancies NGO careers official openings"
        else "$query $location competitors market demand prices feasibility"
        val raw = DeepResearchTool(context, tavilyKey).run(JSONObject()
            .put("query", search.take(500)).put("domain", if (mode == "jobs") "career" else "market").toString())
        return JSONObject().put("mode", mode).put("research", JSONObject(raw))
            .put("requirements", if (mode == "jobs")
                "Separate verified vacancies from general employers; include dates, URLs and eligibility; do not invent openings."
                else "Separate confirmed competitor prices and market data from assumptions; provide transparent scenario assumptions, costs and break-even formula.")
            .toString()
    }
}
