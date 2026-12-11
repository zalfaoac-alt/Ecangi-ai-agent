package org.ecangi.agent.cleanv2.components

import org.junit.Assert.assertEquals
import org.junit.Test

class KeyStatusTextTest {
    @Test fun showsStatusNeverTheKey() {
        assertEquals("Gemini key: saved", KeyStatusText.line("Gemini", true))
        assertEquals("DeepSeek key: missing", KeyStatusText.line("DeepSeek", false))
    }
    @Test fun arabicShowsOnlyKeyPresence() {
        val old = java.util.Locale.getDefault()
        try {
            java.util.Locale.setDefault(java.util.Locale.forLanguageTag("ar-LB"))
            assertEquals("مفتاح Composio: محفوظ", KeyStatusText.line("Composio", true))
            assertEquals("مفتاح DeepSeek: غير محفوظ", KeyStatusText.line("DeepSeek", false))
        } finally {
            java.util.Locale.setDefault(old)
        }
    }
}
