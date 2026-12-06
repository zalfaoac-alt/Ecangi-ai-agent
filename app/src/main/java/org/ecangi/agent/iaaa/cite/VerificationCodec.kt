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
    private const val VERSION = 2

    fun encode(result: Result): String = JSONObject()
        .put("v", VERSION)
        .put("mode", result.mode.name)
        .put("answer", result.answer)
        .put("segments", JSONArray().apply {
            result.segments.forEach { s ->
                put(JSONObject().put("t", s.text).put("s", s.status.name)
                    .put("m", JSONArray().apply { s.markers.forEach { put(it) } })
                    .put("r", s.reason ?: JSONObject.NULL))
            }
        })
        .put("valid", citations(result.validCitations))
        .put("failures", JSONObject().apply { result.citationFailures.forEach { (n, r) -> put(n.toString(), r) } })
        .put("rejected", citations(result.rejected))
        .toString()

    fun decode(raw: String?): Result? {
        if (raw.isNullOrBlank()) return null
        return try {
            val o = AnswerEnvelopeParser.singleObjectOrNull(raw) ?: return null
            val version = o.opt("v") as? Int ?: return null
            val mode = Mode.valueOf(o.getString("mode"))
            if (version != VERSION && !(version == 1 && mode == Mode.CHAT)) return null
            val segs = o.getJSONArray("segments")
            val segments = (0 until segs.length()).map { i ->
                val s = segs.getJSONObject(i)
                val m = s.getJSONArray("m")
                Segment(s.getString("t"), Status.valueOf(s.getString("s")),
                    (0 until m.length()).map { m.opt(it) as? Int ?: return null }, if (s.isNull("r")) null else s.getString("r"))
            }
            val valid = citationsOf(o.getJSONArray("valid"))
            if (valid.keys.any { it !in 1..99 }) return null
            val answer = o.getString("answer")
            if (mode == Mode.RESEARCH && segments.filter { it.status != Status.PLAIN }.map { it.text } !=
                SentenceSplitter.split(answer)) return null
            if (segments.any { s ->
                    if (s.status == Status.DERIVED) true
                    else if (s.status != Status.SUPPORTED) false
                    else {
                        val assertion = VerbatimPassageProof.assertion(s.text)
                        version != VERSION || mode != Mode.RESEARCH || assertion == null ||
                            s.markers.isEmpty() || s.markers != VerbatimPassageProof.markedCitations(s.text) ||
                            s.markers.any { n ->
                                val citation = valid[n]
                                val quote = citation?.quote
                                citation?.sourceId.isNullOrBlank() || quote.isNullOrBlank() ||
                                    !VerbatimPassageProof.matches(VerbatimPassageProof.blocks(quote), quote, assertion)
                            }
                    }
                }) return null
            val failuresJson = o.getJSONObject("failures")
            val failures = linkedMapOf<Int, String>()
            failuresJson.keys().forEach { k -> failures[k.toInt()] = failuresJson.getString(k) }
            val rejected = citationsOf(o.getJSONArray("rejected"))
            if (valid.keys.any { it in failures || it in rejected }) return null
            Result(mode, segments, valid, failures, answer, rejected)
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

    private fun citationsOf(arr: JSONArray): Map<Int, Citation> {
        val out = linkedMapOf<Int, Citation>()
        for (i in 0 until arr.length()) {
            val c = arr.getJSONObject(i)
            val n = c.opt("n") as? Int ?: error("invalid stored citation number")
            require(n !in out) { "duplicate stored citation number" }
            out[n] = Citation(n, if (c.isNull("id")) null else c.getString("id"),
                if (c.isNull("q")) null else c.getString("q"))
        }
        return out
    }
}
