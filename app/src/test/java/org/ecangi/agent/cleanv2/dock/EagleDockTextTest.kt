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
        val line = checkNotNull(EagleDockText.approvalLine(request, "ar"))
        assertTrue(line.contains("90") || line.contains("دقيقة"))
    }

    /** Before: the first 400 characters were shown and the approval covered all of them. */
    @Test fun whatDoesNotFitThePanelIsNeverApprovedThere() {
        assertEquals(null, EagleDockText.approvalLine(PendingToolApproval("2", "remember", "key", "x".repeat(1000)),
            "en"))
        val short = checkNotNull(EagleDockText.approvalLine(PendingToolApproval("3", "remember", "key", "tea at five"),
            "en"))
        assertTrue(short, "key" in short && "tea at five" in short)
    }

    @Test fun anActionWithoutASentenceIsShownInWordsAndNotAsCode() {
        val line = checkNotNull(EagleDockText.approvalLine(PendingToolApproval("4", "some_new_tool", "some_new_tool",
            """{"title":"حليب","days":3}"""), "ar"))
        assertTrue(line, "العنوان: حليب" in line && "الأيام: 3" in line)
        assertFalse(line, "{" in line || "some_new_tool" in line)
    }
}
