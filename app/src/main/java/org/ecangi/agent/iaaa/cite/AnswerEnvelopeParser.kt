package org.ecangi.agent.iaaa.cite

import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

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
        val obj = singleObjectOrNull(body) ?: return Parsed.Invalid("json_parse_failed")
        val mode = when (obj.optString("mode")) {
            "chat" -> CitedAnswerVerifier.Mode.CHAT
            "research" -> CitedAnswerVerifier.Mode.RESEARCH
            else -> return Parsed.Invalid("bad_mode")
        }
        val answerText = obj.opt("answer") as? String ?: return Parsed.Invalid("empty_answer")
        val answer = CitationMarkers.normalize(answerText.trim())
        if (answer.isEmpty()) return Parsed.Invalid("empty_answer")
        val array: JSONArray = when {
            obj.isNull("citations") -> JSONArray()
            else -> obj.optJSONArray("citations") ?: return Parsed.Invalid("bad_citations")
        }
        val citations = ArrayList<CitedAnswerVerifier.Citation>(array.length())
        for (i in 0 until array.length()) {
            val c = array.optJSONObject(i) ?: return Parsed.Invalid("bad_citation")
            val n = c.opt("n") as? Int ?: return Parsed.Invalid("bad_citation_number")
            val ids = ID_KEYS.filterNot(c::isNull).map { key ->
                (c.opt(key) as? String)?.trim() ?: return Parsed.Invalid("bad_source_id")
            }.distinct()
            if (ids.size > 1) return Parsed.Invalid("ambiguous_source_id")
            val quote = if (c.isNull("quote")) null else c.opt("quote") as? String
                ?: return Parsed.Invalid("bad_quote")
            citations += CitedAnswerVerifier.Citation(n, ids.singleOrNull(), quote)
        }
        return Parsed.Ok(AnswerEnvelope(mode, answer, citations))
    }

    /** Consume exactly one object; a quiet parser must not ignore extra bytes in evidence records. */
    internal fun singleObjectOrNull(body: String): JSONObject? {
        return try {
            val reader = JSONTokener(body)
            val parsed = reader.nextValue() as? JSONObject ?: return null
            while (reader.more()) {
                val ch = reader.next()
                if (ch != ' ' && ch != '\t' && ch != '\r' && ch != '\n') return null
            }
            parsed
        } catch (_: Exception) { null }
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
