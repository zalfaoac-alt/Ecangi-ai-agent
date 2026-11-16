package org.ecangi.agent

import com.google.gson.JsonParser
import com.google.gson.JsonObject
import org.json.JSONObject

/** One structural response contract. Prose is permitted only at the provider boundary.
 * Malformed JSON and structured tool attempts must never be converted into prose.
 */
object CentralResponseParser {
    private val fence = Regex("""(?s)^`{3}(?:json)?\s*(.*?)\s*`{3}$""", RegexOption.IGNORE_CASE)
    fun parse(raw: String, allowTextFallback: Boolean = true): String? {
        val text = raw.trim()
        if (text.isEmpty()) return null
        val candidate = fence.matchEntire(text)?.groupValues?.get(1)?.trim() ?: text
        val extracted = extractObject(candidate)
        if (extracted != null) {
            val normalized = validateDecision(extracted) ?: return null
            return normalized.toString()
        }
        // A structured-looking reply is never silently laundered into a final answer.
        if (candidate.startsWith("{") || candidate.startsWith("[") ||
            candidate.startsWith("```") || candidate.contains("\"type\"") &&
            (candidate.contains("\"tool\"") || candidate.contains("\"arguments\""))) return null
        if (!allowTextFallback) return null
        return JSONObject().put("type", "final").put("answer", candidate.take(12000)).toString()
    }

    fun validateDecision(raw: String): JsonObject? = try {
        val parsed = JsonParser.parseString(raw)
        if (!parsed.isJsonObject) null else {
            val obj = parsed.asJsonObject
            val type = obj.get("type")
            val kind = if (type == null) null
                else if (type.isJsonPrimitive && type.asJsonPrimitive.isString) type.asString
                else "__invalid__"
            when (kind) {
                "final", null -> {
                    // Extra metadata is tolerated only for final answers. Never convert
                    // a structured tool-like object into a final response.
                    val answer = obj.get("answer")
                    if (obj.has("tool") || obj.has("arguments") || obj.has("function_call") ||
                        obj.has("tool_calls") || obj.has("action") || obj.has("recipient") ||
                        answer == null || !answer.isJsonPrimitive ||
                        !answer.asJsonPrimitive.isString || answer.asString.isBlank()) null
                    else JsonObject().apply {
                        addProperty("type", "final")
                        addProperty("answer", answer.asString)
                    }
                }
                "tool" -> {
                    val tool = obj.get("tool")
                    val args = obj.get("arguments")
                    if (obj.keySet() == setOf("type", "tool", "arguments") &&
                        tool != null && tool.isJsonPrimitive && tool.asJsonPrimitive.isString &&
                        tool.asString in allowedTools && args != null && args.isJsonObject) obj else null
                }
                else -> null
            }
        }
    } catch (_: Exception) { null }

    private val allowedTools = setOf("clock", "notes_read", "notes_save", "task_query",
        "arithmetic", "send_sms", "make_call", "web_search", "save_memory", "read_memory",
        "open_app", "set_alarm")

    private fun extractObject(text: String): String? {
        val start = text.indexOf('{')
        if (start < 0) return null
        var depth = 0
        var quoted = false
        var escaped = false
        for (i in start until text.length) {
            val ch = text[i]
            if (quoted) {
                if (escaped) escaped = false
                else if (ch == '\\') escaped = true
                else if (ch == '"') quoted = false
            } else when (ch) {
                '"' -> quoted = true
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) return text.substring(start, i + 1)
                }
            }
        }
        return null
    }
}
