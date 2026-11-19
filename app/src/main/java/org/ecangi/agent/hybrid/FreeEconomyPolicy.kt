package org.ecangi.agent.hybrid

import android.content.Context
import org.ecangi.agent.GroqKeyStore
import java.time.LocalDate
import java.time.ZoneOffset

/**
 * Automatic inference is limited to explicit no-charge routes authorized by
 * the owner. A key alone never proves a provider is free.
 */
object FreeEconomyPolicy {
    val priority = listOf(CloudService.OPENROUTER_FREE, CloudService.GROQ_FREE,
        CloudService.GEMINI)

    fun allowed(service: CloudService): Boolean = service in priority

    fun candidates(online: Boolean, enabled: Map<CloudService, Boolean>,
                   keyed: Set<CloudService>, blocked: Set<CloudService>,
                   preferred: CloudService): List<CloudService> {
        if (!online) return emptyList()
        return priority.filter { enabled[it] == true && it in keyed && it !in blocked }
            .sortedWith(compareBy({ if (it == preferred) 0 else 1 },
                { priority.indexOf(it) }))
    }

    /** Fixed zero-price/free-plan eligible IDs; user cannot substitute paid IDs. */
    fun fixedFreeModel(service: CloudService): String? = when (service) {
        CloudService.OPENROUTER_FREE -> "openrouter/free"
        CloudService.GROQ_FREE -> "openai/gpt-oss-120b"
        CloudService.GEMINI -> "gemini-2.5-flash-lite"
        else -> null
    }

    fun maySendAutomatically(service: CloudService, ownerEnabled: Boolean): Boolean =
        allowed(service) && ownerEnabled && fixedFreeModel(service) != null
}

/**
 * Free-plan attestation and circuit-breaker. Billing plans live on provider
 * dashboards, not on the device. No request is made to a non-attested account.
 */
class FreeEconomySettings(private val context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(
        "ignacio_zero_cost_v1", Context.MODE_PRIVATE)

    fun enabled(service: CloudService): Boolean =
        FreeEconomyPolicy.allowed(service) &&
            prefs.getBoolean("enabled_" + service.name, false)

    fun setEnabled(service: CloudService, enabled: Boolean) {
        require(FreeEconomyPolicy.allowed(service)) {
            "This provider is not eligible for automatic no-charge routing"
        }
        check(prefs.edit().putBoolean("enabled_" + service.name, enabled).commit()) {
            "Could not save no-charge route"
        }
    }

    fun available(service: CloudService, now: Long = System.currentTimeMillis()): Boolean {
        val day = java.time.Instant.ofEpochMilli(now).atZone(ZoneOffset.UTC)
            .toLocalDate().toString()
        val attempts = if (prefs.getString("usage_day", "") == day)
            prefs.getInt("openrouter_requests", 0) else 0
        return now >= prefs.getLong("blocked_until_" + service.name, 0L) &&
            (service != CloudService.OPENROUTER_FREE || attempts < 50)
    }

    /** OpenRouter's published free plan limit is 50 attempts/day. */
    fun recordAttempt(service: CloudService, now: Long = System.currentTimeMillis()) {
        if (service != CloudService.OPENROUTER_FREE) return
        synchronized(FreeEconomyPolicy) {
            val day = java.time.Instant.ofEpochMilli(now).atZone(ZoneOffset.UTC)
                .toLocalDate().toString()
            val count = if (prefs.getString("usage_day", "") == day)
                prefs.getInt("openrouter_requests", 0) else 0
            check(count < 50) { "OPENROUTER_FREE_DAILY_LIMIT_REACHED" }
            check(prefs.edit().putString("usage_day", day)
                .putInt("openrouter_requests", count + 1).commit()) {
                "Could not account for free calls; request blocked"
            }
        }
    }

    fun block(service: CloudService, httpCode: Int,
              retryAfterSeconds: Long? = null,
              now: Long = System.currentTimeMillis()) {
        val seconds = when (httpCode) {
            429 -> (retryAfterSeconds ?: 180L).coerceIn(30L, 3600L)
            401, 402, 403, 404, 422 -> 3600L
            else -> 90L
        }
        check(prefs.edit().putLong("blocked_until_" + service.name,
            now + seconds * 1000).commit()) {
            "Could not persist free route cooldown"
        }
    }

    fun candidates(preferred: CloudService, connected: Boolean): List<CloudService> {
        val keyed = FreeEconomyPolicy.priority.filter {
            runCatching { GroqKeyStore(context, it.keyStoreId).read().isNotBlank() }
                .getOrDefault(false)
        }.toSet()
        val enabled = FreeEconomyPolicy.priority.associateWith { this.enabled(it) }
        val blocked = FreeEconomyPolicy.priority.filterNot { available(it) }.toSet()
        return FreeEconomyPolicy.candidates(connected, enabled, keyed, blocked, preferred)
    }
}
