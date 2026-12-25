package org.ecangi.agent.cleanv2.components

import org.junit.Assert.assertTrue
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
    @Test fun arabicFormCopyCoversEntrySaveFailureAndSecureStorage() {
        assertEquals("مفتاح Composio", KeyStatusText.field("Composio", true))
        assertEquals("حفظ مفتاح Composio", KeyStatusText.save("Composio", true))
        assertEquals("حُفظ مفتاح Composio بأمان", KeyStatusText.saved("Composio", true))
        assertEquals("أدخل مفتاح Composio أولاً.", KeyStatusText.failed("Composio", "Fixture", true, true))
        assertEquals("التخزين الآمن غير متاح.", KeyStatusText.settingsError("Secure storage unavailable", true))
    }

    @Test fun aClosedStorageIsNotCalledAMissingKey() {
        for (arabic in listOf(true, false)) {
            val closed = KeyStatusText.line("Gemini", present = false, arabic = arabic, closed = true)
            assertTrue(closed != KeyStatusText.line("Gemini", false, arabic))
            assertEquals(KeyStatusText.line("Gemini", true, arabic),
                KeyStatusText.line("Gemini", present = true, arabic = arabic, closed = false))
        }
        assertTrue("لم تُحذف" in KeyStatusText.settingsError(KeyStatusText.CLOSED, true))
    }
}
