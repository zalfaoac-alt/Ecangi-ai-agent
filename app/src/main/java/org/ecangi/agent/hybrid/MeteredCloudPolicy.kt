package org.ecangi.agent.hybrid

import android.content.Context
import org.ecangi.agent.GroqKeyStore
import java.time.Instant
import java.time.ZoneOffset

/**
 * Explicit owner opt-in to a chargeable API. Does not create an account,
 * buy credits or control the vendor's invoice. Historical DAILY CALL LIMIT is not an
 * absolute USD spend limit; owner must also configure provider-side limits.
 */
object MeteredCloudPolicy {
    val services = listOf(CloudService.DEEPSEEK, CloudService.GEMINI, CloudService.OPENAI)
    fun eligible(service: CloudService): Boolean = service in services
    fun validDailyCalls(value: Int): Boolean = value in 1..50
}

class MeteredCloudSettings(context: Context) {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences("ignacio_metered_v1", Context.MODE_PRIVATE)

    fun authorized(service: CloudService): Boolean =
        MeteredCloudPolicy.eligible(service) &&
            prefs.getBoolean("enabled_" + service.name, false)

    fun dailyCallLimit(service: CloudService): Int =
        prefs.getInt("limit_" + service.name, 5).coerceIn(1, 50)

    fun setAuthorization(service: CloudService, consent: Boolean, maxCalls: Int) {
        require(MeteredCloudPolicy.eligible(service)) { "Only named metered providers may be authorized" }
        require(MeteredCloudPolicy.validDailyCalls(maxCalls))
        if (consent) {
            check(GroqKeyStore(app, service.keyStoreId).read().isNotBlank()) {
                "Save the selected API key before authorizing metered requests"
            }
        }
        check(prefs.edit().putBoolean("enabled_" + service.name, consent)
            .putInt("limit_" + service.name, maxCalls).commit()) {
            "Failed to persist the owner's metered API authorization"
        }
    }

    fun checkReady(service: CloudService) {
        check(MeteredCloudPolicy.eligible(service)) { "SELECT_A_PAID_CLOUD_PROVIDER" }
        check(authorized(service)) { "PAID_API_CONSENT_REQUIRED" }
        check(GroqKeyStore(app, service.keyStoreId).read().isNotBlank()) {
            "CLOUD_API_KEY_NOT_CONFIGURED"
        }
    }

    fun recordAttempt(service: CloudService, now: Long = System.currentTimeMillis()) {
        synchronized(MeteredCloudPolicy) {
            checkReady(service)
            val today = Instant.ofEpochMilli(now).atZone(ZoneOffset.UTC).toLocalDate().toString()
            val key = "calls_" + service.name
            val dayKey = "day_" + service.name
            val used = if (prefs.getString(dayKey, null) == today) prefs.getInt(key, 0) else 0
            // Usage accounting only: the local historical cap is NOT a quota gate.
            // The provider's HTTP 429 and billing limits are authoritative.
            // Count BEFORE the network call, including network errors/timeouts.
            check(prefs.edit().putString(dayKey, today).putInt(key, used + 1).commit()) {
                "Could not reserve a metered call"
            }
        }
    }

    fun usedToday(service: CloudService, now: Long = System.currentTimeMillis()): Int {
        val today = Instant.ofEpochMilli(now).atZone(ZoneOffset.UTC).toLocalDate().toString()
        return if (prefs.getString("day_" + service.name, null) == today)
            prefs.getInt("calls_" + service.name, 0) else 0
    }
}
