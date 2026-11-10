package org.ecangi.agent

import org.junit.Assert.*
import org.junit.Test

class SecretRedactorTest {
    @Test fun redactsMockProviderSecrets() {
        val input = "failure gsk_abc123 sk-or-v1-secret123 sk-secret123 AIzaAbc123 Bearer sensitive"
        val safe = SecretRedactor.sanitizeErrorMessage(input)
        assertTrue(safe.contains("gsk_***"))
        assertTrue(safe.contains("sk-or-v1-***"))
        assertTrue(safe.contains("sk-***"))
        assertTrue(safe.contains("AIza***"))
        assertFalse(safe.contains("abc123"))
        assertFalse(safe.contains("secret123"))
        assertFalse(safe.contains("sensitive"))
    }
    @Test fun diagnosticExportDoesNotContainMockKey() {
        ProviderDiagnostics.record("groq", "groq", "test", 500, "HTTP 500 gsk_abc123")
        assertFalse(ProviderDiagnostics.exportJson().contains("gsk_abc123"))
    }
}
