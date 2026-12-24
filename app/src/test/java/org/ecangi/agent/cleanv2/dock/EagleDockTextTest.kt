package org.ecangi.agent.cleanv2.dock

import org.ecangi.agent.cleanv2.PendingToolApproval
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EagleDockTextTest {
    @Test fun everyTextExistsInEveryLanguage() {
        for (lang in listOf("ar", "en", "fr")) for (key in EagleDockText.Key.values())
            assertTrue("$lang $key", EagleDockText.text(key, lang).isNotBlank())
    }

    @Test fun arabicTextsAreArabicAndEnglishOnesAreNot() {
        assertTrue(EagleDockText.text(EagleDockText.Key.WORKING, "ar").contains("إيجل"))
        assertFalse(EagleDockText.text(EagleDockText.Key.WORKING, "en").contains("إيجل"))
    }

    @Test fun markdownMarksAreRemovedForThePanel() {
        assertEquals("عنوان\n• بند\nنص مهم", EagleDockText.plain("## عنوان\n- بند\n**نص** مهم"))
    }

    @Test fun approvalLineUsesAPlainSentenceForPhoneTools() {
        val request = PendingToolApproval("1", "set_timer", "", "{\"seconds\":90}")
        val line = EagleDockText.approvalLine(request, "ar")
        assertTrue(line.contains("90") || line.contains("دقيقة"))
    }

    @Test fun approvalLineFallsBackToTheClippedPreview() {
        val request = PendingToolApproval("2", "remember", "key", "x".repeat(1000))
        assertTrue(EagleDockText.approvalLine(request, "en").length < 600)
    }
}
