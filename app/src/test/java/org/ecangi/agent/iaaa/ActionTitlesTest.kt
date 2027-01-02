package org.ecangi.agent.iaaa

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class ActionTitlesTest {
    @Test fun everyLabelExistsInHisThreeLanguages() {
        ActionTitles.tools.forEach { t -> listOf("ar", "fr", "en").forEach {
            assertFalse(t, ActionTitles.of(t, it).isNullOrBlank()) } }
    }

    @Test fun toolsSeenAsOtherActionOnHisPhoneNowHaveNames() {
        // Owner's phone, Dec 12 2026: learn_lesson and the Gmail tools appeared as "إجراء آخر".
        assertEquals("حفظ درس", ActionTitles.of("learn_lesson", "ar"))
        assertEquals("فتح رسالة Gmail", ActionTitles.of("gmail_open", "ar"))
        assertEquals("Read Gmail messages", ActionTitles.of("gmail_list", "en"))
        assertNull(ActionTitles.of("not_a_tool", "ar"))
    }
}
