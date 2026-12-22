package org.ecangi.agent.iaaa.mcp

import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/** Reads the official MCP registry. A listing there is a lead, never a guarantee: everything found is YELLOW at best. */
internal class McpRegistrySource(
    private val get: (String) -> String = ::httpGet
) {
    data class Candidate(val name: String, val description: String, val url: String, val version: String)

    /** One page of leads; [more] is true when the registry says further pages exist that were not read. */
    class Page(val candidates: List<Candidate>, val more: Boolean)

    /**
     * Candidates for [query]: active, latest version, with a remote streamable-http https endpoint. Only the first page
     * is read, and the result says so. An answer that is not a registry page at all is a failure, never "no results".
     */
    fun search(query: String, limit: Int = 20): Page {
        val text = query.trim().take(80)
        val url = "$BASE?limit=${limit.coerceIn(1, 50)}&version=latest&search=" + URLEncoder.encode(text, "UTF-8")
        return if (text.length < 2) Page(emptyList(), false) else page(get(url)) ?: throw McpFailure("MALFORMED")
    }

    companion object {
        const val BASE = "https://registry.modelcontextprotocol.io/v0.1/servers"
        private const val OFFICIAL = "io.modelcontextprotocol.registry/official"
        private const val MAX_BYTES = 1_000_000

        fun parse(json: String): List<Candidate> = page(json)?.candidates.orEmpty()

        /** null = not a registry page (malformed), which is different from a page with no usable servers. */
        fun page(json: String): Page? {
            val root = runCatching { JSONObject(json) }.getOrNull()
            val rows = root?.optJSONArray("servers")
            val more = root?.optJSONObject("metadata")?.optString("nextCursor").orEmpty().isNotEmpty()
            return if (rows == null) null else Page(candidates(rows), more)
        }

        private fun candidates(rows: org.json.JSONArray): List<Candidate> {
            val seen = mutableSetOf<String>()
            return (0 until rows.length()).mapNotNull { rows.optJSONObject(it) }
                .mapNotNull { candidate(it) }
                .filter { seen.add(it.url) }
        }

        private fun current(row: JSONObject): Boolean {
            val meta = row.optJSONObject("_meta")?.optJSONObject(OFFICIAL) ?: return true
            return meta.optString("status", "active") == "active" &&
                (!meta.has("isLatest") || meta.optBoolean("isLatest"))
        }

        private fun candidate(row: JSONObject): Candidate? {
            val server = row.optJSONObject("server")?.takeIf { current(row) }
            val remotes = server?.optJSONArray("remotes")
            val remote = remotes?.let { r -> (0 until r.length()).mapNotNull { r.optJSONObject(it) } }
                ?.firstOrNull { it.optString("type") == "streamable-http" && reachable(it.optString("url")) }
            return if (server == null || remote == null) null else Candidate(
                server.optString("name").take(120), server.optString("description").take(300),
                remote.optString("url"), server.optString("version"),
            )
        }

        private fun reachable(url: String): Boolean = runCatching { McpTransport.checkedUri(url) }.isSuccess

        /** For one search begun in generation [born]: a later stop ends it, and [started] can cancel it. */
        fun scoped(born: Long?, started: (okhttp3.Call) -> Unit) = McpRegistrySource { httpGet(it, born, started) }

        private fun httpGet(url: String): String = httpGet(url, McpAuthority.current()) {}

        private fun httpGet(url: String, born: Long?, started: (okhttp3.Call) -> Unit): String {
            fun live() = born != null && McpAuthority.current() == born
            if (!live()) throw McpFailure("STOPPED")
            val client = OkHttpClient.Builder().followRedirects(false).connectTimeout(8, TimeUnit.SECONDS)
                .readTimeout(15, TimeUnit.SECONDS).build()
            val call = client.newCall(Request.Builder().url(url).header("Accept", "application/json").build())
            return McpTransport.tracked(call) {
                started(call)
                // Asked again once the call can be cancelled: a stop in between would otherwise miss it.
                if (!live()) throw McpFailure("STOPPED")
                call.execute().use { r ->
                    if (!r.isSuccessful) throw McpFailure("HTTP_${r.code}")
                    val source = r.body?.source() ?: throw McpFailure("EMPTY")
                    if (source.request(MAX_BYTES.toLong() + 1)) throw McpFailure("TOO_LARGE")
                    source.readByteArray().toString(Charsets.UTF_8).also { if (!live()) throw McpFailure("STOPPED") }
                }
            }
        }
    }
}
