package org.ecangi.agent

import org.json.JSONArray
import org.json.JSONObject

/** Routing is pure policy: no network, credentials, Android state or provider execution. */
data class RoutingDecision(
    val eligibleProviders: List<String>,
    val requiredCapabilities: Set<String> = emptySet(),
    val fallbackAllowed: Boolean = false,
    val selectionReason: String,
    val policyVersion: Int = 1
)

interface RoutingPolicy {
    fun decide(turns: JSONArray): RoutingDecision
}

/** Production: DeepSeek for text, existing Gemini-only route for media. */
object ProductionRoutingPolicy : RoutingPolicy {
    override fun decide(turns: JSONArray): RoutingDecision =
        if (ProviderRoutingPolicy.isMedia(turns))
            RoutingDecision(listOf("gemini"), setOf("vision"), false, "Existing media route")
        else RoutingDecision(listOf("deepseek"), emptySet(), false, "DeepSeek-only text production")
}

/** Explicitly injected providers retain the legacy ordering for deterministic contract tests. */
object InjectedProviderRoutingPolicy : RoutingPolicy {
    override fun decide(turns: JSONArray): RoutingDecision =
        RoutingDecision(ProviderRoutingPolicy.order(turns),
            if (ProviderRoutingPolicy.isMedia(turns)) setOf("vision") else emptySet(),
            !ProviderRoutingPolicy.isMedia(turns), "Injected provider compatibility")
}

/** Legacy pure policy retained for compatibility; production uses ProductionRoutingPolicy. */
object ProviderRoutingPolicy {
    private val textOrder = listOf("groq", "deepseek", "openrouter", "gemini", "cloudflare")
    fun isMedia(turns: JSONArray): Boolean = (0 until turns.length()).any { index ->
        val content = turns.optJSONObject(index)?.optString("content").orEmpty()
        content.contains("[IGNACIO_IMAGE_JPEG_BASE64]") || content.contains("[IGNACIO_VIDEO")
    }
    fun order(turns: JSONArray): List<String> =
        if (isMedia(turns)) listOf("gemini") else textOrder

    fun isAgentResponseValid(raw: String): Boolean = runCatching {
        val root = JSONObject(raw)
        when (root.optString("type")) {
            "final" -> root.has("answer") && root.opt("answer") is String
            "tool" -> root.optString("tool").isNotBlank() && root.optJSONObject("arguments") != null
            else -> false
        }
    }.getOrDefault(false)
}
