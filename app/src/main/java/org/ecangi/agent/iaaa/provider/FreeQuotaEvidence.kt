package org.ecangi.agent.iaaa.provider

import org.json.JSONObject

private const val DAILY_QUOTA_ERROR_CODE = 3036.0

/** Only the provider documented daily quota signals, never an error message or mere HTTP 429. */
internal object FreeQuotaEvidence {
    fun directDaily(host: String, raw: String, remainingRequests: String?): Boolean = when (host) {
        "api.groq.com" -> remainingRequests?.trim()?.toLongOrNull() == 0L
        "api.cloudflare.com" -> runCatching {
            val errors = JSONObject(raw).optJSONArray("errors") ?: return@runCatching false
            (0 until errors.length()).any { (errors.optJSONObject(it)?.opt("code") as? Number)?.toDouble(
                ) == DAILY_QUOTA_ERROR_CODE }
        }.getOrDefault(false)
        else -> false
    }

    internal fun group(model: BackupModel, key: String): String = "free_quota_" +
        model.copy(model = "quota", stream = false, contextLimit = null).fingerprint(key)

    data class Counter(val limit: Int, val remaining: Int)

    fun openRouterCounter(raw: String): Counter? = runCatching {
        val count = JSONObject(raw).getJSONObject("data").getJSONObject("free_model_daily_requests")
        fun integer(field: String): Int? = (count.opt(field) as? Number)?.toDouble()
            ?.takeIf { it.isFinite() && it in 0.0..Int.MAX_VALUE.toDouble() && it % 1 == 0.0 }?.toInt()
        val limit = integer("limit")?.takeIf { it > 0 } ?: return@runCatching null
        val remaining = integer("remaining")?.takeIf { it <= limit } ?: return@runCatching null
        Counter(limit, remaining)
    }.getOrNull()

    fun openRouterDaily(raw: String): Boolean = openRouterCounter(raw)?.remaining == 0
}
