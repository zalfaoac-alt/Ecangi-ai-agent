package org.ecangi.agent.iaaa.cite

import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

enum class ClaimType(val wire: String) {
    CURRENT_FACT("current_fact"), GENERAL_FACT("general_fact"), APP_DATA("app_data"),
    ACTION_OUTCOME("action_outcome"), MEMORY_RECALL("memory_recall"), CALCULATION("calculation")
}

data class AnswerEnvelope(
    val mode: CitedAnswerVerifier.Mode,
    val answer: String,
    val citations: List<CitedAnswerVerifier.Citation>,
    val confidence: Map<ClaimType, Double> = emptyMap()
)

/**
 * Parses {"mode","answer","citations","confidence"}; a bare object or one ```json fence, nothing else. Each field must be
 * of its own type (COM-R01): org.json would turn an object into prose, 1.9 into 1, and stop reading at a second object.
 */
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
        val obj = try { single(body) } catch (_: Exception) { null } ?: return Parsed.Invalid("json_parse_failed")
        val mode = when (obj.opt("mode")) {
            "chat" -> CitedAnswerVerifier.Mode.CHAT
            "research" -> CitedAnswerVerifier.Mode.RESEARCH
            else -> return Parsed.Invalid("bad_mode")
        }
        // Android's org.json returns "null" from optString for JSON null, so check isNull first.
        val written = if (obj.isNull("answer")) "" else obj.opt("answer") as? String ?: return Parsed.Invalid("bad_answer")
        if (written.trim().isEmpty()) return Parsed.Invalid("empty_answer")
        val array: JSONArray = when {
            obj.isNull("citations") -> JSONArray()
            else -> obj.optJSONArray("citations") ?: return Parsed.Invalid("bad_citations")
        }
        val citations = ArrayList<CitedAnswerVerifier.Citation>(array.length())
        for (i in 0 until array.length()) {
            val c = array.optJSONObject(i) ?: return Parsed.Invalid("bad_citation")
            // Models sometimes rename the key; the value is still checked against pages read in this request.
            val idKey = ID_KEYS.firstOrNull { !c.isNull(it) }
            val n = when (val value = c.opt("n")) { is Int -> value.toLong(); is Long -> value; else -> null }
            if (n == null || n !in 1L..99L) return Parsed.Invalid("bad_citation_number")
            citations += CitedAnswerVerifier.Citation(
                n = n.toInt(),
                sourceId = idKey?.let { c.opt(it) as? String ?: return Parsed.Invalid("bad_citation") },
                quote = if (c.isNull("quote")) null else c.opt("quote") as? String ?: return Parsed.Invalid("bad_citation")
            )
        }
        val declared = citations.mapTo(HashSet()) { it.n }
        val answer = LiteralSpans.prose(written.trim()) { part ->
            CitationMarkers.normalize(WesternDigits.of(part), declared)
        }
        return Parsed.Ok(AnswerEnvelope(mode, answer, citations, readConfidence(obj)))
    }

    /** One object and nothing after it; null otherwise. */
    private fun single(body: String): JSONObject? {
        val reader = JSONTokener(body)
        val value = reader.nextValue() as? JSONObject
        return value.takeIf { reader.nextClean() == '\u0000' }
    }

    /** Model confidence is an observation only; never a source, receipt, permission or verdict. */
    internal fun readConfidence(envelope: JSONObject): Map<ClaimType, Double> {
        val values = envelope.optJSONObject("confidence") ?: return emptyMap()
        return buildMap {
            for (type in ClaimType.entries) {
                val number = (values.opt(type.wire) as? Number)?.toDouble() ?: continue
                if (number.isFinite() && number in 0.0..1.0) put(type, number)
            }
        }
    }

    /** Missing/malformed is null, distinct from an explicit empty list. Legacy envelopes remain readable. */
    internal fun actionClaims(raw: String): List<String>? {
        val obj = runCatching { single(unfence(raw)) }.getOrNull() ?: return null
        val claims = obj.optJSONArray("claimed_actions") ?: return null
        if (claims.length() > 48) return null
        return (0 until claims.length()).map { i ->
            val id = claims.opt(i) as? String ?: return null
            if (id.length !in 1..80 || id.any { it !in 'a'..'z' && it !in '0'..'9' && it != '_' }) return null
            id
        }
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
