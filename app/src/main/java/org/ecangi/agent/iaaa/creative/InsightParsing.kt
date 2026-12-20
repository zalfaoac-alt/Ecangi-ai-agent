package org.ecangi.agent.iaaa.creative

import org.json.JSONArray
import org.json.JSONObject

/** Pure parsing of model replies and tool output. Tolerant: anything malformed becomes "nothing", never a guess. */
internal object InsightParsing {

    private fun arrayIn(reply: String): JSONArray? {
        val start = reply.indexOf('[')
        val end = reply.lastIndexOf(']')
        if (start < 0 || end <= start) return null
        return try { JSONArray(reply.substring(start, end + 1)) } catch (_: Exception) { null }
    }

    private fun objectIn(reply: String?): JSONObject? {
        if (reply == null) return null
        val start = reply.indexOf('{')
        val end = reply.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        return try { JSONObject(reply.substring(start, end + 1)) } catch (_: Exception) { null }
    }

    /** The boolean field of a JSON object in the reply. Anything unreadable is false: no support is claimed. */
    fun bool(reply: String?, field: String): Boolean = objectIn(reply)?.optBoolean(field, false) ?: false

    fun stringList(reply: String?): List<String> {
        if (reply == null) return emptyList()
        val arr = arrayIn(reply) ?: return emptyList()
        return (0 until arr.length()).mapNotNull { arr.optString(it, "").trim().takeIf { s -> s.isNotEmpty() }?.take(300) }
    }

    private fun strings(arr: JSONArray?): List<String> =
        if (arr == null) emptyList() else (0 until arr.length()).mapNotNull { arr.optString(it, "").trim().takeIf { s -> s.isNotEmpty() }?.take(300) }

    private fun claimed(arr: JSONArray?): List<ClaimedFact> {
        if (arr == null) return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val text = o.optString("text").trim().takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            ClaimedFact(text.take(300), o.optString("ref").trim().takeIf { it.isNotEmpty() && it != "null" })
        }
    }

    fun intent(reply: String?): Intent? {
        val o = objectIn(reply) ?: return null
        val route = when (o.optString("route").trim().lowercase()) { "direct" -> Route.DIRECT; "analytic" -> Route.ANALYTIC; else -> return null }
        val depth = when (o.optString("depth").trim().lowercase()) { "quick" -> Depth.QUICK; "deep" -> Depth.DEEP; else -> Depth.AUTO }
        return Intent(route, depth)
    }

    fun goalDraft(reply: String?): GoalDraft? {
        val o = objectIn(reply) ?: return null
        return GoalDraft(strings(o.optJSONArray("success_criteria")), claimed(o.optJSONArray("facts")),
            claimed(o.optJSONArray("constraints")), strings(o.optJSONArray("assumptions")), strings(o.optJSONArray("missing")))
    }

    /** Groups of indexes; an unreadable reply is null (the engine then says grouping was unavailable). */
    fun groups(reply: String?): List<List<Int>>? {
        val o = objectIn(reply) ?: return null
        val arr = o.optJSONArray("groups") ?: return null
        return (0 until arr.length()).mapNotNull { i ->
            val g = arr.optJSONArray(i) ?: return@mapNotNull null
            (0 until g.length()).map { g.optInt(it, -1) }.filter { it >= 0 }.takeIf { it.size >= 2 }
        }
    }

    fun verdict(reply: String?): EvidenceVerdict? {
        val o = objectIn(reply) ?: return null
        val stance = when (o.optString("stance").trim().lowercase()) { "supports" -> Stance.SUPPORTS; "contradicts" -> Stance.CONTRADICTS; else -> Stance.NEUTRAL }
        return EvidenceVerdict(o.optBoolean("same_mechanism", false), o.optBoolean("same_domain", false), stance,
            o.optString("quote").trim().take(600), o.optBoolean("source_has_directives", false))
    }

    fun feasibility(reply: String?): FeasibilityDraft? {
        val o = objectIn(reply) ?: return null
        val ev = o.optJSONArray("evidence") ?: JSONArray()
        val cites = (0 until ev.length()).mapNotNull { i ->
            val c = ev.optJSONObject(i) ?: return@mapNotNull null
            val quote = c.optString("quote").trim().take(600).takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            Cite(c.optString("source_id").trim().takeIf { it.isNotEmpty() && it != "null" },
                c.optString("context_ref").trim().takeIf { it.isNotEmpty() && it != "null" }, quote)
        }
        val p = o.optJSONObject("pre_mortem") ?: JSONObject()
        return FeasibilityDraft(cites, PreMortem(p.optString("failure_cause").trim().take(400),
            p.optString("first_reversible_step").trim().take(400), p.optString("missing_evidence").trim().take(400)))
    }

    /** Raw ideas. An unreadable reply is an empty list; a missing or non-numeric probability is "unknown", not zero. */
    fun candidates(reply: String?): List<RawCandidate> {
        if (reply == null) return emptyList()
        val arr = arrayIn(reply) ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val p: Double? = if (o.has("probability") && !o.isNull("probability")) {
                val v = o.opt("probability")
                if (v is Number) v.toDouble() else v?.toString()?.trim()?.toDoubleOrNull() ?: Double.NaN
            } else null
            RawCandidate(o.optString("title").trim().take(160), o.optString("mechanism").trim().take(800),
                o.optString("why_overlooked").trim().take(500), o.optString("first_step").trim().take(400),
                o.optString("risk").trim().take(400), o.optString("domain").trim().take(120),
                o.optString("search_query").trim().take(180), p)
        }
    }

    /** The web_search output: a failed search is null, an empty one is an empty list. */
    fun searchHits(searchJson: String): List<SearchHit>? = try {
        val root = JSONObject(searchJson)
        if (root.has("ok") && !root.optBoolean("ok", true)) null
        else {
            val results = root.optJSONArray("results") ?: JSONArray()
            (0 until results.length()).mapNotNull { i ->
                val r = results.optJSONObject(i) ?: return@mapNotNull null
                val url = r.optString("url").trim()
                if (url.isEmpty()) null
                else SearchHit(url.take(1000), r.optString("title").take(250), r.optString("snippet").ifBlank { r.optString("content") }.take(500))
            }
        }
    } catch (_: Exception) { null }

    /** The read_web_page output: only a successful read with text is a page. */
    fun pageText(json: String, fallbackUrl: String, nowMs: Long): PageText? = try {
        val o = JSONObject(json)
        val text = o.optString("text")
        if (!o.optBoolean("success", false) || text.isBlank()) null
        else PageText(o.optString("url").ifBlank { fallbackUrl }, o.optJSONObject("declared")?.optString("title").orEmpty(), text,
            if (o.has("retrievedAt")) o.optLong("retrievedAt") * 1000L else nowMs)
    } catch (_: Exception) { null }
}
