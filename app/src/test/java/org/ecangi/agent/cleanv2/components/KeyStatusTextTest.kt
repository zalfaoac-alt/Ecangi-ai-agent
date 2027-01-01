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

    @Test fun everyTextNamesItsServiceInBothLanguages() {
        for (arabic in listOf(true, false)) {
            val texts = listOf(KeyStatusText.field("Exa", arabic), KeyStatusText.save("Exa", arabic),
                KeyStatusText.saved("Exa", arabic), KeyStatusText.failed("Exa", "IOException", arabic, empty = true),
                KeyStatusText.failed("Exa", "IOException", arabic, empty = false),
                KeyStatusText.line("Exa", present = false, arabic = arabic, closed = true))
            assertTrue(texts.all { "Exa" in it })
            assertTrue(texts.all { text -> text.any { it in '\u0600'..'\u06FF' } == arabic })
        }
        assertEquals("other", KeyStatusText.settingsError("other", false))
        assertTrue(KeyStatusText.settingsError("other", true) != KeyStatusText.settingsError("Enter a key.", true))
    }
}
