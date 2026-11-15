package org.ecangi.agent

import org.json.JSONObject

/**
 * Accept strict agent decisions unchanged. Convert only clearly inert, non-JSON prose
 * into final answers. Reject malformed JSON and possible tool/action requests.
 */
object SafeFinalResponse {
    private val actionPattern = Regex(
        """(?i)\\b(send_sms|make_call|open_app|save_memory|notes_save|set_alarm|web_search|read_memory|task_query|arithmetic|clock|tool|execute|invoke)\\b|أرسل رسالة|اتصل بـ|نفّذ الأمر"""
    )

    fun normalize(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isBlank()) return null
        if (ProviderRoutingPolicy.isAgentResponseValid(trimmed)) return trimmed

        val withoutFence = trimmed
            .removePrefix("```json").removePrefix("```JSON")
            .removePrefix("```").removeSuffix("```").trim()
        if (ProviderRoutingPolicy.isAgentResponseValid(withoutFence)) return withoutFence

        // JSON-shaped replies, partial JSON, and code fences must not be converted to prose.
        if (withoutFence.startsWith("{") || withoutFence.startsWith("[") ||
            withoutFence.contains("```") || trimmed.startsWith("```") ||
            actionPattern.containsMatchIn(withoutFence)) return null
        // Prevent model error payloads from being displayed as a successful final answer.
        if (runCatching { JSONObject(withoutFence) }.isSuccess) return null
        return JSONObject().put("type", "final").put("answer", withoutFence.take(12000)).toString()
    }
}
