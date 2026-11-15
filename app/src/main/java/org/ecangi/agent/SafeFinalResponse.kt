package org.ecangi.agent
import org.json.JSONObject

/** Normalize inert model prose, but never turn malformed tool decisions into final answers. */
object SafeFinalResponse {
    private val actionPattern = Regex(
        """(?i)\b(send_sms|make_call|open_app|save_memory|notes_save|set_alarm|web_search|read_memory|task_query|arithmetic|clock|tool|execute|invoke)\b|أرسل رسالة|اتصل بـ|نفّذ الأمر"""
    )
    fun normalize(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        if (ProviderRoutingPolicy.isAgentResponseValid(trimmed)) return trimmed
        val fenced = Regex("""(?s)^\x60{3}(?:json)?\s*(.*?)\s*\x60{3}$""", RegexOption.IGNORE_CASE)
            .matchEntire(trimmed)?.groupValues?.get(1)?.trim()
        if (fenced != null && ProviderRoutingPolicy.isAgentResponseValid(fenced)) return fenced
        // An embedded JSON decision is accepted only if it has a valid agent contract.
        val candidate = fenced ?: trimmed
        val start = candidate.indexOf('{')
        if (start >= 0) {
            var depth = 0
            var quoted = false
            var escaped = false
            for (i in start until candidate.length) {
                val ch = candidate[i]
                if (quoted) {
                    if (escaped) escaped = false
                    else if (ch == '\\') escaped = true
                    else if (ch == '"') quoted = false
                } else {
                    if (ch == '"') quoted = true
                    else if (ch == '{') depth++
                    else if (ch == '}') {
                        depth--
                        if (depth == 0) {
                            val fragment = candidate.substring(start, i + 1)
                            if (ProviderRoutingPolicy.isAgentResponseValid(fragment)) return fragment
                            break
                        }
                    }
                }
            }
        }
        // Reject any structured/partial action rather than laundering it into harmless prose.
        if (candidate.startsWith("{") || candidate.startsWith("[") ||
            candidate.contains("\x60\x60\x60") ||
            actionPattern.containsMatchIn(candidate)) return null
        if (runCatching { JSONObject(candidate) }.isSuccess) return null
        return JSONObject().put("type", "final").put("answer", candidate.take(12000)).toString()
    }
}
