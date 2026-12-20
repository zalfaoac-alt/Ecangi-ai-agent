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

    /** Candidates for [query]: active, latest version, with a remote streamable-http https endpoint. */
    fun search(query: String, limit: Int = 20): List<Candidate> {
        val text = query.trim().take(80)
        if (text.length < 2) return emptyList()
        val url = "$BASE?limit=${limit.coerceIn(1, 50)}&version=latest&search=" + URLEncoder.encode(text, "UTF-8")
        return parse(get(url))
    }

    companion object {
        const val BASE = "https://registry.modelcontextprotocol.io/v0.1/servers"
        private const val OFFICIAL = "io.modelcontextprotocol.registry/official"
        private const val MAX_BYTES = 1_000_000

        fun parse(json: String): List<Candidate> {
            val rows = runCatching { JSONObject(json).optJSONArray("servers") }.getOrNull() ?: return emptyList()
            val seen = mutableSetOf<String>()
            return (0 until rows.length()).mapNotNull { rows.optJSONObject(it) }.mapNotNull { row ->
                val meta = row.optJSONObject("_meta")?.optJSONObject(OFFICIAL)
                if (meta != null && meta.optString("status", "active") != "active") return@mapNotNull null
                if (meta != null && meta.has("isLatest") && !meta.optBoolean("isLatest")) return@mapNotNull null
                val server = row.optJSONObject("server") ?: return@mapNotNull null
                val remotes = server.optJSONArray("remotes") ?: return@mapNotNull null
                val remote = (0 until remotes.length()).mapNotNull { remotes.optJSONObject(it) }
                    .firstOrNull { it.optString("type") == "streamable-http" && runCatching { McpTransport.checkedUri(it.optString("url")) }.isSuccess }
                    ?: return@mapNotNull null
                val url = remote.optString("url")
                if (!seen.add(url)) return@mapNotNull null
                Candidate(server.optString("name").take(120), server.optString("description").take(300), url, server.optString("version"))
            }
        }

        private fun httpGet(url: String): String {
            if (McpAuthority.current() == null) throw McpFailure("STOPPED")
            val client = OkHttpClient.Builder().followRedirects(false).connectTimeout(8, TimeUnit.SECONDS)
                .readTimeout(15, TimeUnit.SECONDS).build()
            val call = client.newCall(Request.Builder().url(url).header("Accept", "application/json").build())
            return McpTransport.tracked(call) {
                call.execute().use { r ->
                    if (!r.isSuccessful) throw McpFailure("HTTP_${r.code}")
                    val source = r.body?.source() ?: throw McpFailure("EMPTY")
                    if (source.request(MAX_BYTES.toLong() + 1)) throw McpFailure("TOO_LARGE")
                    source.readByteArray().toString(Charsets.UTF_8)
                }
            }
        }
    }
}
