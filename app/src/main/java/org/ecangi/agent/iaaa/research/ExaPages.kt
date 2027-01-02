package org.ecangi.agent.iaaa.research

import kotlinx.coroutines.CancellationException
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.ecangi.agent.iaaa.SafePublicPageFetcher
import org.ecangi.agent.iaaa.SourceLedger
import org.ecangi.agent.iaaa.awaitCancellable
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * Exa search with page text in the same call, as Exa documents it (POST https://api.exa.ai/search,
 * header x-api-key, contents.text.maxCharacters) and as the original deep-research project does with its
 * search-and-scrape provider. Each page text is recorded in the SourceLedger, so it gets a sourceId and
 * goes through the same verbatim-quote check as a page Eagle read itself. No key or any failure: null.
 */
class ExaPages(
    private val key: () -> String,
    private val ledger: SourceLedger,
    private val client: OkHttpClient = OkHttpClient.Builder().callTimeout(40, TimeUnit.SECONDS).build(),
    private val maxChars: Int = 8000
) {
    /** [published]/[author]: as the search provider reports them (C5.1); not independently verified. */
    data class Hit(val url: String, val title: String, val text: String, val published: String = "",
        val author: String = "")

    companion object {
        fun body(query: String, n: Int, maxChars: Int, site: String = "", since: String = ""): String = JSONObject()
            .apply {
            if (site.isNotEmpty()) put("includeDomains", JSONArray().put(site))
            if (since.isNotEmpty()) put("startPublishedDate", since + "T00:00:00.000Z")
        }.put("query", query.take(200))
            .put("type", "auto").put("numResults", n)
            .put("contents", JSONObject().put("text", JSONObject().put("maxCharacters", maxChars))).toString()

        fun parse(raw: String): List<Hit> {
            val rows = JSONObject(raw).optJSONArray("results") ?: JSONArray()
            return (0 until rows.length()).mapNotNull { i ->
                val o = rows.optJSONObject(i) ?: return@mapNotNull null
                val url = o.optString("url")
                val text = o.optString("text").trim()
                if (!url.startsWith("https://") || text.length < 200) null
                else Hit(url, o.optString("title"), text, o.optString("publishedDate").take(40), o.optString("author")
                    .take(200))
            }
        }

        fun sha256(text: String): String = MessageDigest.getInstance("SHA-256").digest(text.toByteArray())
            .joinToString("") { "%02x".format(it) }
    }

    val enabled: Boolean get() = runCatching { key().isNotBlank() }.getOrDefault(false)

    suspend fun search(query: String, n: Int): List<Hit>? {
        val secret = runCatching { key().trim() }.getOrDefault("")
        if (secret.isEmpty()) return null
        return try {
            val request = Request.Builder().url("https://api.exa.ai/search").header("x-api-key", secret)
                .post(body(query, n, maxChars).toRequestBody("application/json".toMediaType())).build()
            client.awaitCancellable(request) { r ->
                check(r.isSuccessful) { "Exa HTTP ${r.code}" }
                parse(r.body?.string().orEmpty())
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    /** Records the hit like a page read by read_web_page and returns that tool's JSON output (with sourceId). */
    fun record(hit: Hit): String? {
        val text = hit.text.take(SafePublicPageFetcher.MAX_CHARS)
        val meta = listOf("title" to hit.title, "published" to hit.published, "author" to hit.author)
            .filter { it.second.isNotBlank() }.associate { it.first to it.second.take(200) }
        val page = SafePublicPageFetcher.Page(hit.url, true, 200, text, null, text.length, "exa", false, sha256(text),
            meta)
        val id = runCatching { ledger.record(page)?.sourceId }.getOrNull() ?: return null
        return JSONObject().put("url", hit.url).put("success", true).put("httpCode", 200).put(
            "failureReason", JSONObject.NULL)
            .put("contentLength", text.length).put("truncated", false).put("extractor", "exa").put("sourceId", id)
            .put("text", text).put("verification", "PUBLIC_PAGE_UNTRUSTED")
            .apply { if (meta.isNotEmpty()) put("declared", JSONObject(meta)).put(
                "declaredNote", "reported by the search provider, not independently verified") }
            .toString()
    }
}
