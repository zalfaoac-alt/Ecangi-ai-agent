package org.ecangi.agent

import org.json.JSONObject

/** Plain text is inert; only a complete, explicit JSON tool object may request tools. */
object ResponseNormalizer {
    fun normalize(raw: String): String {
        val trimmed = raw.trim().removePrefix("```json").removePrefix("```JSON")
            .removePrefix("```").removeSuffix("```").trim()
        val candidate = if (trimmed.startsWith("{") && trimmed.endsWith("}")) trimmed else
            trimmed.substringAfter('{', "").let {
                if (it.isNotEmpty() && trimmed.contains('}')) "{" + it.substringBeforeLast('}') + "}" else ""
            }
        val parsed = runCatching { JSONObject(candidate) }.getOrNull()
        if (parsed != null) {
            if (parsed.optString("type") == "final" && parsed.opt("answer") is String &&
                parsed.optString("answer").isNotBlank()) return parsed.toString()
            if (parsed.optString("type") == "tool" && candidate == trimmed &&
                parsed.optString("tool").isNotBlank() && parsed.optJSONObject("arguments") != null)
                return parsed.toString()
        }
        return JSONObject().put("type", "final").put("answer",
            trimmed.take(12000).ifBlank { "لم يقدم المزوّد إجابة قابلة للعرض." }).toString()
    }
}
