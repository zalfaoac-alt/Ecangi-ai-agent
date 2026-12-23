package org.ecangi.agent.iaaa.provider

import org.json.JSONObject

/** Only the provider documented daily quota signals, never an error message or mere HTTP 429. */
internal object FreeQuotaEvidence {
    fun directDaily(host: String, raw: String, remainingRequests: String?): Boolean = when (host) {
        "api.groq.com" -> remainingRequests?.trim()?.toLongOrNull() == 0L
        "api.cloudflare.com" -> runCatching {
            val errors = JSONObject(raw).optJSONArray("errors") ?: return@runCatching false
            (0 until errors.length()).any { (errors.optJSONObject(it)?.opt("code") as? Number)?.toDouble() == 3036.0 }
        }.getOrDefault(false)
        else -> false
    }

    fun openRouterDaily(raw: String): Boolean = runCatching {
        val count = JSONObject(raw).getJSONObject("data").getJSONObject("free_model_daily_requests")
        // Reject absent or invalid fields; a tier's public ceiling alone is not an exhaustion signal.
        (count.opt("limit") as? Number)?.toDouble()?.let { it.isFinite() && it >= 1 && it % 1 == 0.0 } == true &&
            (count.opt("remaining") as? Number)?.toDouble() == 0.0
    }.getOrDefault(false)
}
