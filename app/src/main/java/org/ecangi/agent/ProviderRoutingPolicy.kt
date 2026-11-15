package org.ecangi.agent

import org.json.JSONArray

/** Pure, deterministic routing policy; network access remains in SmartRouter. */
object ProviderRoutingPolicy {
    private val textOrder = listOf("deepseek")
    fun order(turns: JSONArray): List<String> {
        val vision = (0 until turns.length()).any { index ->
            val content = turns.optJSONObject(index)?.optString("content").orEmpty()
            content.contains("[IGNACIO_IMAGE_JPEG_BASE64]") || content.contains("[IGNACIO_VIDEO")
        }
        return if (vision) emptyList() else textOrder
    }
    fun isAgentResponseValid(raw: String): Boolean = CentralResponseParser.validateDecision(raw) != null
}
