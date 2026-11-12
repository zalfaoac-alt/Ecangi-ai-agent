package org.ecangi.agent

import org.junit.Assert.*
import org.junit.Test
import java.net.SocketTimeoutException

class ProviderHealthTrackerTest {
    @Test fun rateLimitStartsTenMinuteCooldownAndExpires() {
        var time = 1000L
        val tracker = ProviderHealthTracker(clock = { time })
        tracker.recordFailure("groq", GroqHttpException(429))
        assertEquals(ProviderHealthStatus.COOLDOWN, tracker.status("groq").status)
        assertEquals(600_000L, tracker.status("groq").remainingMs)
        time += 600_000L
        assertEquals(ProviderHealthStatus.AVAILABLE, tracker.status("groq").status)
    }
    @Test fun server500StartsCooldown() {
        val tracker = ProviderHealthTracker(clock = { 0L })
        tracker.recordFailure("groq", GroqHttpException(500))
        assertEquals(ProviderHealthStatus.COOLDOWN, tracker.status("groq").status)
    }
    @Test fun unauthorizedRequiresChangedCredential() {
        val tracker = ProviderHealthTracker()
        tracker.recordFailure("groq", GroqHttpException(401), "old-key")
        assertEquals(ProviderHealthStatus.DISABLED_KEY, tracker.status("groq", "old-key").status)
        assertEquals(ProviderHealthStatus.AVAILABLE, tracker.status("groq", "new-key").status)
    }
    @Test fun timeoutIsDiagnosedWithoutCooldown() {
        val tracker = ProviderHealthTracker()
        tracker.recordFailure("groq", SocketTimeoutException("secret"))
        assertEquals(ProviderHealthStatus.AVAILABLE, tracker.status("groq").status)
        assertTrue(tracker.status("groq").reason.contains("Timeout"))
    }
    @Test fun successClearsFailure() {
        val tracker = ProviderHealthTracker()
        tracker.recordFailure("groq", GroqHttpException(429))
        tracker.recordSuccess("groq")
        assertEquals(ProviderHealthStatus.AVAILABLE, tracker.status("groq").status)
    }
}
