package org.ignacio.next.network

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class SearchLead(val title: String, val url: String, val extract: String)
data class SearchOutcome(val leads: List<SearchLead>, val attempted: Int, val error: String?) {
    fun asEvidence(): String = leads.joinToString("\n") {
        "Title: ${it.title}\nURL: ${it.url}\nSnippet: ${it.extract}"
    }
}

/** Structured JSON search through fixed HTTPS public hosts; results are unverified leads. */
class PublicResearch(private val client: OkHttpClient = OkHttpClient.Builder()
    .connectTimeout(10, TimeUnit.SECONDS).readTimeout(13, TimeUnit.SECONDS)
    .callTimeout(17, TimeUnit.SECONDS).retryOnConnectionFailure(false).build()) {
    private val endpoints = listOf("https://search.sapti.me/search",
        "https://searx.be/search", "https://search.ononoki.org/search")

    suspend fun search(query: String): SearchOutcome = withContext(Dispatchers.IO) {
        if (query.isBlank()) return@withContext SearchOutcome(emptyList(), 0, "Empty query")
        val leads = LinkedHashMap<String, SearchLead>()
        var error = "No structured results returned"
        var attempted = 0
        for (endpoint in endpoints) {
            attempted++
            val url = endpoint.toHttpUrl().newBuilder()
                .addQueryParameter("q", query.take(220))
                .addQueryParameter("format", "json").build()
            val request = Request.Builder().url(url)
                .header("Accept", "application/json").get().build()
            try {
                client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful ||
                        !response.header("Content-Type").orEmpty().lowercase().contains("json")) {
                        error = "Search rejected structured JSON: HTTP ${response.code}"
                        return@use
                    }
                    val text = response.body?.string().orEmpty()
                    if (text.length > 900_000) {
                        error = "Search payload too large"
                        return@use
                    }
                    val items = JSONObject(text).optJSONArray("results")
                        ?: return@use
                    for (index in 0 until minOf(5, items.length())) {
                        val item = items.optJSONObject(index) ?: continue
                        val address = item.optString("url")
                        val parsed = runCatching { address.toHttpUrl() }.getOrNull()
                        if (parsed?.scheme != "https" || parsed.host.isBlank() ||
                            parsed.username.isNotBlank() || parsed.password.isNotBlank()) continue
                        val lead = SearchLead(item.optString("title").take(180),
                            address.take(700), item.optString("content").take(1000))
                        if (lead.title.isNotBlank()) leads.putIfAbsent(address, lead)
                    }
                }
            } catch (ex: Exception) {
                error = "Search endpoint failed: ${ex.javaClass.simpleName}"
            }
            if (leads.size >= 4) break
        }
        SearchOutcome(leads.values.toList(), attempted, if (leads.isEmpty()) error else null)
    }
}
