package org.ecangi.agent.iaaa.cite

import org.json.JSONArray
import org.json.JSONObject

data class AnswerEnvelope(
    val mode: CitedAnswerVerifier.Mode,
    val answer: String,
    val citations: List<CitedAnswerVerifier.Citation>
)

/** Parses {"mode","answer","citations"}; a bare object or one ```json fence, nothing else. */
object AnswerEnvelopeParser {
    sealed interface Parsed {
        data class Ok(val envelope: AnswerEnvelope) : Parsed
        data class Invalid(val reason: String) : Parsed
    }

    private val ID_KEYS = listOf("sourceId", "source_id", "sourceID", "source")

    fun isLegacyClaimsArray(raw: String): Boolean = unfence(raw).startsWith("[")

    fun looksLikeEnvelope(raw: String): Boolean {
        val t = raw.trim()
        if (t.startsWith("```") && !t.startsWith("```json") &&
            !t.removePrefix("```").trimStart().startsWith("{")) return false
        val body = unfence(t)
        return body.startsWith("{") || body.take(400).contains("\"answer\"")
    }

    fun looksLikeJson(raw: String): Boolean {
        val t = raw.trim()
        return t.startsWith("{") || t.startsWith("[") || t.startsWith("```")
    }

    fun parse(raw: String): Parsed {
        val body = unfence(raw)
        if (!body.startsWith("{")) return Parsed.Invalid("no_json_object")
        val obj = try { JSONObject(body) } catch (_: Exception) { return Parsed.Invalid("json_parse_failed") }
        val mode = when (obj.optString("mode")) {
            "chat" -> CitedAnswerVerifier.Mode.CHAT
            "research" -> CitedAnswerVerifier.Mode.RESEARCH
            else -> return Parsed.Invalid("bad_mode")
        }
        // Android's org.json returns "null" from optString for JSON null, so check isNull first.
        val answer = if (obj.isNull("answer")) "" else CitationMarkers.normalize(obj.optString("answer").trim())
        if (answer.isEmpty()) return Parsed.Invalid("empty_answer")
        val array: JSONArray = when {
            obj.isNull("citations") -> JSONArray()
            else -> obj.optJSONArray("citations") ?: return Parsed.Invalid("bad_citations")
        }
        val citations = ArrayList<CitedAnswerVerifier.Citation>(array.length())
        for (i in 0 until array.length()) {
            val c = array.optJSONObject(i) ?: return Parsed.Invalid("bad_citation")
            // Models sometimes rename the key; the value is still checked against pages read in this request.
            val idKey = ID_KEYS.firstOrNull { !c.isNull(it) }
            citations += CitedAnswerVerifier.Citation(
                n = c.optInt("n", -1),
                sourceId = idKey?.let { c.optString(it) },
                quote = if (c.isNull("quote")) null else c.optString("quote")
            )
        }
        return Parsed.Ok(AnswerEnvelope(mode, answer, citations))
    }

    private fun unfence(raw: String): String {
        var t = raw.trim()
        if (t.startsWith("```")) {
            t = t.removePrefix("```").removePrefix("json").removePrefix("JSON").trim()
            if (t.endsWith("```")) t = t.removeSuffix("```").trim()
        }
        return t
    }
}
