package org.ecangi.agent.iaaa.creative

import org.json.JSONArray
import org.json.JSONObject

/** Pure parsing of model replies and search output. Tolerant: anything malformed becomes an empty result. */
internal object InsightParsing {

    /** The JSON array inside a reply, even when the model wrapped it in prose or a code fence. */
    private fun arrayIn(reply: String): JSONArray? {
        val start = reply.indexOf('[')
        val end = reply.lastIndexOf(']')
        if (start < 0 || end <= start) return null
        return try { JSONArray(reply.substring(start, end + 1)) } catch (_: Exception) { null }
    }

    /** The boolean field of a JSON object in the reply. Anything unreadable is false: no support is claimed. */
    fun bool(reply: String?, field: String): Boolean {
        if (reply == null) return false
        val start = reply.indexOf('{')
        val end = reply.lastIndexOf('}')
        if (start < 0 || end <= start) return false
        return try { JSONObject(reply.substring(start, end + 1)).optBoolean(field, false) } catch (_: Exception) { false }
    }

    fun stringList(reply: String?): List<String> {
        if (reply == null) return emptyList()
        val arr = arrayIn(reply) ?: return emptyList()
        return (0 until arr.length()).mapNotNull { arr.optString(it, "").trim().takeIf { s -> s.isNotEmpty() }?.take(300) }
    }

    fun insights(reply: String?): List<Insight> {
        if (reply == null) return emptyList()
        val arr = arrayIn(reply) ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val sources = o.optJSONArray("sources")?.let { s -> (0 until s.length()).map { s.optString(it).trim() } }.orEmpty()
            Insight(o.optString("claim").trim(), sources, o.optString("action").trim())
        }
    }

    /** One short search query, single line, no quotation marks. */
    fun query(reply: String?, fallback: String): String {
        val q = reply?.lineSequence()?.firstOrNull { it.isNotBlank() }?.trim()?.trim('"', '«', '»', '“', '”')?.take(150)
        return if (q.isNullOrBlank()) fallback else q
    }

    /** The web_search output: results with a title, url and optional snippet. */
    fun findings(searchJson: String, idFor: (String) -> String): List<Finding> = try {
        val results = JSONObject(searchJson).optJSONArray("results") ?: JSONArray()
        (0 until results.length()).mapNotNull { i ->
            val r = results.optJSONObject(i) ?: return@mapNotNull null
            val url = r.optString("url").trim()
            if (url.isEmpty()) return@mapNotNull null
            Finding(idFor(url), r.optString("title").take(250), url.take(1000), r.optString("snippet").take(500))
        }
    } catch (_: Exception) { emptyList() }
}
