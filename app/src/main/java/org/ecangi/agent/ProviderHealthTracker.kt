package org.ecangi.agent

import java.net.SocketTimeoutException
import java.util.concurrent.ConcurrentHashMap

enum class ProviderHealthStatus { AVAILABLE, COOLDOWN, DISABLED_KEY }
data class ProviderHealth(val status: ProviderHealthStatus, val reason: String, val remainingMs: Long)

class ProviderHealthTracker(
    private val clock: () -> Long = System::currentTimeMillis,
    private val cooldownMs: Long = 600_000L
) {
    private data class Entry(val status: ProviderHealthStatus, val reason: String, val until: Long, val credential: String?)
    private val entries = ConcurrentHashMap<String, Entry>()
    private fun isPrimary(provider: String) = provider == "deepseek"

    fun status(provider: String, credential: String? = null): ProviderHealth {
        if (!isPrimary(provider)) return ProviderHealth(ProviderHealthStatus.AVAILABLE, "Inactive provider", 0)
        val entry = entries[provider] ?: return ProviderHealth(ProviderHealthStatus.AVAILABLE, "", 0)
        if (entry.status == ProviderHealthStatus.DISABLED_KEY && credential != null && entry.credential != credential) {
            entries.remove(provider, entry)
            return ProviderHealth(ProviderHealthStatus.AVAILABLE, "", 0)
        }
        val remaining = (entry.until - clock()).coerceAtLeast(0)
        if (entry.status == ProviderHealthStatus.COOLDOWN && remaining == 0L) {
            entries.remove(provider, entry)
            return ProviderHealth(ProviderHealthStatus.AVAILABLE, "", 0)
        }
        return ProviderHealth(entry.status, entry.reason, remaining)
    }

    fun recordFailure(provider: String, error: Exception, credential: String? = null) {
        if (!isPrimary(provider)) return
        val code = when (error) {
            is GroqHttpException -> error.statusCode
            is ProviderHttpException -> error.statusCode
            else -> null
        }
        val reason = when {
            code == 401 -> "HTTP 401: invalid credential"
            code == 429 -> "HTTP 429: rate limited"
            code == 500 -> "HTTP 500: provider server error"
            error is SocketTimeoutException -> "Timeout: network or provider unavailable"
            else -> if (code != null) "HTTP $code" else error.javaClass.simpleName
        }
        when (code) {
            401 -> entries[provider] = Entry(ProviderHealthStatus.DISABLED_KEY, reason, 0L, credential)
            429, 500 -> entries[provider] = Entry(ProviderHealthStatus.COOLDOWN, reason, clock() + cooldownMs, null)
            else -> entries[provider] = Entry(ProviderHealthStatus.AVAILABLE, reason, 0L, null)
        }
    }
    fun recordSuccess(provider: String) { if (isPrimary(provider)) entries.remove(provider) }
    fun snapshot(providers: Collection<String>, credential: (String) -> String? = { null }): Map<String, ProviderHealth> =
        providers.filter(::isPrimary).associateWith { status(it, credential(it)) }
}
