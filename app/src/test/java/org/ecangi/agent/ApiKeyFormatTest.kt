package org.ecangi.agent

import org.junit.Assert.*
import org.junit.Test

class ApiKeyFormatTest {
    @Test fun rejectsBlankAndWrongProvider() {
        assertFalse(ApiKeyFormat.isValid("groq", ""))
        assertFalse(ApiKeyFormat.isValid("groq", "AIza" + "a".repeat(40)))
        assertFalse(ApiKeyFormat.isValid("gemini", "gsk_" + "a".repeat(40)))
        assertFalse(ApiKeyFormat.isValid("unknown", "sk-" + "a".repeat(40)))
    }
    @Test fun acceptsPlausibleProviderSpecificPrefixes() {
        assertTrue(ApiKeyFormat.isValid("groq", "gsk_" + "a".repeat(35)))
        assertTrue(ApiKeyFormat.isValid("gemini", "AIza" + "a".repeat(35)))
        assertTrue(ApiKeyFormat.isValid("deepseek", "sk-" + "a".repeat(35)))
        assertTrue(ApiKeyFormat.isValid("openrouter", "sk-or-v1-" + "a".repeat(35)))
        assertTrue(ApiKeyFormat.isValid("cloudflare", "a".repeat(40)))
    }
    @Test fun rejectsWhitespaceAndTooShortValues() {
        assertFalse(ApiKeyFormat.isValid("groq", " gsk_" + "a".repeat(35)))
        assertFalse(ApiKeyFormat.isValid("groq", "gsk_short"))
        assertFalse(ApiKeyFormat.isValid("gemini", "AIza" + "a".repeat(4)))
        assertFalse(ApiKeyFormat.isValid("deepseek", "sk-" + "a".repeat(35) + "\n"))
    }
}
