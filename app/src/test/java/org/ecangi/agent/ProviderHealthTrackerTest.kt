package org.ecangi.agent

import org.junit.Assert.*
import org.junit.Test
import java.net.SocketTimeoutException

class ProviderHealthTrackerTest {
    @Test fun rateLimitStartsTenMinuteCooldownAndExpires() {
        var time = 1000L
        val tracker = ProviderHealthTracker(clock = { time })
        tracker.recordFailure("deepseek", ProviderHttpException(429, "DeepSeek"))
        assertEquals(ProviderHealthStatus.COOLDOWN, tracker.status("deepseek").status)
        assertEquals(600_000L, tracker.status("deepseek").remainingMs)
        time += 600_000L
        assertEquals(ProviderHealthStatus.AVAILABLE, tracker.status("deepseek").status)
    }
    @Test fun server500StartsCooldown() {
        val tracker = ProviderHealthTracker(clock = { 0L })
        tracker.recordFailure("deepseek", ProviderHttpException(500, "DeepSeek"))
        assertEquals(ProviderHealthStatus.COOLDOWN, tracker.status("deepseek").status)
    }
    @Test fun unauthorizedRequiresChangedCredential() {
        val tracker = ProviderHealthTracker()
        tracker.recordFailure("deepseek", ProviderHttpException(401, "DeepSeek"), "old-key")
        assertEquals(ProviderHealthStatus.DISABLED_KEY, tracker.status("deepseek", "old-key").status)
        assertEquals(ProviderHealthStatus.AVAILABLE, tracker.status("deepseek", "new-key").status)
    }
    @Test fun timeoutIsDiagnosedWithoutCooldown() {
        val tracker = ProviderHealthTracker()
        tracker.recordFailure("deepseek", SocketTimeoutException("secret"))
        assertEquals(ProviderHealthStatus.AVAILABLE, tracker.status("deepseek").status)
        assertTrue(tracker.status("deepseek").reason.contains("Timeout"))
    }
    @Test fun successClearsFailure() {
        val tracker = ProviderHealthTracker()
        tracker.recordFailure("deepseek", ProviderHttpException(429, "DeepSeek"))
        tracker.recordSuccess("deepseek")
        assertEquals(ProviderHealthStatus.AVAILABLE, tracker.status("deepseek").status)
    }
}
