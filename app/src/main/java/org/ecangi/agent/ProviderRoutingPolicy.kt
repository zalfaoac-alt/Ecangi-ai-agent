package org.ecangi.agent

import org.json.JSONArray
import org.json.JSONObject

/** Pure, deterministic routing policy; network access remains in SmartRouter. */
object ProviderRoutingPolicy {
    private val textOrder = listOf("groq", "deepseek", "openrouter", "gemini", "cloudflare")
    fun order(turns: JSONArray): List<String> {
        val vision = (0 until turns.length()).any { index ->
            val content = turns.optJSONObject(index)?.optString("content").orEmpty()
            content.contains("[IGNACIO_IMAGE_JPEG_BASE64]") || content.contains("[IGNACIO_VIDEO")
        }
        return if (vision) listOf("gemini") else textOrder
    }
    fun isAgentResponseValid(raw: String): Boolean = runCatching {
        val root = JSONObject(raw)
        when (root.optString("type")) {
            "final" -> root.has("answer") && root.opt("answer") is String
            "tool" -> root.optString("tool").isNotBlank() && root.optJSONObject("arguments") != null
            else -> false
        }
    }.getOrDefault(false)
}
