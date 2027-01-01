package org.ecangi.agent.iaaa.cite

import org.ecangi.agent.iaaa.cite.CitedAnswerVerifier.Citation
import org.ecangi.agent.iaaa.cite.CitedAnswerVerifier.Mode
import org.ecangi.agent.iaaa.cite.CitedAnswerVerifier.Result
import org.ecangi.agent.iaaa.cite.CitedAnswerVerifier.Segment
import org.ecangi.agent.iaaa.cite.CitedAnswerVerifier.Status
import org.json.JSONArray
import org.json.JSONObject

/**
 * Stores a verification result next to its chat message, so the labels survive leaving the app,
 * a screen rebuild or a phone restart. decode returns null for anything it cannot read in full;
 * the screen then shows "verification details unavailable" instead of a clean-looking answer.
 */
object VerificationCodec {
    private const val VERSION = 1

    fun encode(result: Result): String = JSONObject()
        .put("v", VERSION)
        .put("mode", result.mode.name)
        .put("answer", result.answer)
        .put("segments", JSONArray(result.segments.map(::segmentJson)))
        .put("valid", citations(result.validCitations))
        .put("failures", JSONObject().apply { result.citationFailures.forEach { (n, r) -> put(n.toString(), r) } })
        .put("rejected", citations(result.rejected))
        // C5.1: each marker's (source, quote) pairs; absent in results saved before C5 (decoded as empty).
        .put("bound", boundJson(result))
        .apply { result.memorySourceLanguage?.let { put("memorySourceLanguage", it) } }
        .apply { if (result.usedPrivate) put("usedPrivate", true) }
        .toString()

    private fun segmentJson(s: Segment): JSONObject = JSONObject().put("t", s.text).put("s", s.status.name)
        .put("m", JSONArray().apply { s.markers.forEach { put(it) } })
        .put("r", s.reason ?: JSONObject.NULL).apply { s.basis?.let { put("b", it) } }

    private fun boundJson(result: Result): JSONArray = JSONArray().apply {
        result.bound.forEach { (_, list) -> list.forEach { citation ->
            put(JSONObject().put("n", citation.n).put("id", citation.sourceId ?: JSONObject.NULL)
                .put("q", citation.quote ?: JSONObject.NULL))
        } }
    }

    fun decode(raw: String?): Result? {
        if (raw.isNullOrBlank()) return null
        return try {
            val o = org.ecangi.agent.iaaa.StrictJson.objectOrNull(raw) ?: return null
            if (o.opt("v") != VERSION) return null
            if (o.has("usedPrivate") && o.opt("usedPrivate") !is Boolean) return null
            if (o.has("bound") && o.opt("bound") !is JSONArray) return null
            if (o.has("memorySourceLanguage") && o.opt("memorySourceLanguage") !is String) return null
            val segs = o.getJSONArray("segments")
            val segments = (0 until segs.length()).map { i ->
                val s = segs.getJSONObject(i)
                val m = s.getJSONArray("m")
                Segment(s.getString("t"), Status.valueOf(s.getString("s")),
                    (0 until m.length()).map { requireNotNull(m.opt(it) as? Int) }, if (s.isNull("r")) null else s.getString("r"),
                    s.optString("b").takeIf { it.isNotEmpty() })
            }
            val failuresJson = o.getJSONObject("failures")
            val failures = linkedMapOf<Int, String>()
            failuresJson.keys().forEach { k -> failures[k.toInt()] = failuresJson.getString(k) }
            Result(Mode.valueOf(o.getString("mode")), segments, citationsOf(o.getJSONArray("valid")),
                failures, o.getString("answer"), citationsOf(o.getJSONArray("rejected")), boundOf(o.optJSONArray("bound")),
                o.optString("memorySourceLanguage").takeIf { it in setOf("en", "ar", "fr") }, o.optBoolean("usedPrivate"))
        } catch (_: Exception) {
            null
        }
    }

    private fun citations(map: Map<Int, Citation>) = JSONArray().apply {
        map.values.forEach { c ->
            put(JSONObject().put("n", c.n).put("id", c.sourceId ?: JSONObject.NULL)
                .put("q", c.quote ?: JSONObject.NULL))
        }
    }

    private fun boundOf(arr: JSONArray?): Map<Int, List<Citation>> {
        if (arr == null) return emptyMap()
        val out = linkedMapOf<Int, MutableList<Citation>>()
        for (i in 0 until arr.length()) {
            val c = arr.getJSONObject(i)
            val n = requireNotNull(c.opt("n") as? Int)
            out.getOrPut(n) { mutableListOf() } += Citation(n, if (c.isNull("id")) null else c.getString("id"),
                if (c.isNull("q")) null else c.getString("q"))
        }
        return out
    }

    private fun citationsOf(arr: JSONArray): Map<Int, Citation> {
        val out = linkedMapOf<Int, Citation>()
        for (i in 0 until arr.length()) {
            val c = arr.getJSONObject(i)
            val n = requireNotNull(c.opt("n") as? Int)
            require(n !in out) { "Duplicate citation marker" }
            out[n] = Citation(n, if (c.isNull("id")) null else c.getString("id"),
                if (c.isNull("q")) null else c.getString("q"))
        }
        return out
    }
}
