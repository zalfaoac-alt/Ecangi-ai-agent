package org.ecangi.agent.iaaa.provider

import org.json.JSONObject

private const val BASE_LATENCY_MILLIS = 1000L
private const val DAILY_HOLD_MILLIS = 900_000L
private const val FAILURE_BACKOFF_MILLIS = 30_000L
private const val MAX_FAILURE_COUNT = 8
private const val MAX_LATENCY_MILLIS = 120_000L

/** Persistent observations; cooldown expiry allows re-evaluation on the next authorized request, not paid probes. */
internal data class DynamicProviderHealth(val estimateMillis: Long = 0, val failures: Int = 0,
                                          val blockedUntilMillis: Long = 0, val quotaLimit: Int? = null,
                                          val quotaRemaining: Int? = null, val quotaCheckedAtMillis: Long = 0,
                                          val dailyQuotaBlocked: Boolean = false) {
    val score: Long get() = (if (estimateMillis > 0) estimateMillis
        else BASE_LATENCY_MILLIS) + failures * BASE_LATENCY_MILLIS
    fun available(now: Long): Boolean = now >= blockedUntilMillis
    fun succeeded(elapsedMillis: Long): DynamicProviderHealth =
        copy(estimateMillis = if (estimateMillis <= 0) elapsedMillis.coerceAtLeast(1) else
            (estimateMillis * 3 + elapsedMillis.coerceAtLeast(1)) / 4, failures = 0, blockedUntilMillis = 0,
                dailyQuotaBlocked = false)
    fun failed(now: Long, daily: Boolean, permanent: Boolean = false): DynamicProviderHealth {
        val count = (failures + 1).coerceAtMost(MAX_FAILURE_COUNT)
        val delay = if (daily) DAILY_HOLD_MILLIS else FAILURE_BACKOFF_MILLIS * (1L shl count)
        return copy(failures = count, blockedUntilMillis = if (permanent) Long.MAX_VALUE else now + delay,
            dailyQuotaBlocked = daily && !permanent, quotaRemaining = if (daily) 0 else quotaRemaining,
            quotaCheckedAtMillis = if (daily) maxOf(now, quotaCheckedAtMillis) else quotaCheckedAtMillis)
    }
    fun quota(counter: FreeQuotaEvidence.Counter, now: Long): DynamicProviderHealth {
        if (now <= quotaCheckedAtMillis || counter.limit <= 0 || counter.remaining !in 0..counter.limit) return this
        val renewed = dailyQuotaBlocked && counter.remaining > 0
        return copy(quotaLimit = counter.limit, quotaRemaining = counter.remaining, quotaCheckedAtMillis = now,
            blockedUntilMillis = if (renewed) 0 else blockedUntilMillis,
            dailyQuotaBlocked = dailyQuotaBlocked && !renewed)
    }
    fun encode(): JSONObject = JSONObject().put("latency", estimateMillis).put("failures", failures)
        .put("until", blockedUntilMillis).put("quotaLimit", quotaLimit ?: JSONObject.NULL)
        .put("quotaRemaining", quotaRemaining ?: JSONObject.NULL).put("quotaChecked", quotaCheckedAtMillis)
        .put("dailyQuotaBlocked", dailyQuotaBlocked)
    companion object {
        fun decode(value: JSONObject?): DynamicProviderHealth = DynamicProviderHealth(
            value?.optLong("latency")?.coerceIn(0, MAX_LATENCY_MILLIS) ?: 0,
            value?.optInt("failures")?.coerceIn(0, MAX_FAILURE_COUNT) ?: 0,
            value?.optLong("until")?.coerceAtLeast(0) ?: 0,
            value?.optInt("quotaLimit", -1)?.takeIf { it > 0 },
            value?.optInt("quotaRemaining", -1)?.takeIf { it >= 0 },
            value?.optLong("quotaChecked")?.coerceAtLeast(0) ?: 0,
            value?.optBoolean("dailyQuotaBlocked") == true)
    }
}
