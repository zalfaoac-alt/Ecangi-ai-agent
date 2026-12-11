package org.ecangi.agent.cleanv2.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EagleDrawerTest {
    @Test fun everyMovedControlIsReachableFromTheSideMenu() {
        val shown = DrawerEntry.shown(inTemporaryChat = false)
        assertEquals(DrawerEntry.values().toList(), shown)
        listOf(DrawerEntry.CHATS, DrawerEntry.TEMPORARY, DrawerEntry.MEMORY, DrawerEntry.BACKGROUND_TASKS,
            DrawerEntry.LONG_TASKS, DrawerEntry.VOICE, DrawerEntry.SETTINGS).forEach { assertTrue(it in shown) }
    }

    @Test fun aTemporaryChatDoesNotOfferAnotherTemporaryChat() {
        val shown = DrawerEntry.shown(inTemporaryChat = true)
        assertFalse(DrawerEntry.TEMPORARY in shown)
        assertTrue(DrawerEntry.SETTINGS in shown && DrawerEntry.MEMORY in shown)
    }

    @Test fun entryTagsAreUniqueForScreenTests() {
        assertEquals(DrawerEntry.values().size, DrawerEntry.values().map { it.tag }.toSet().size)
    }

    /** Owner's test, Dec 11 2026: the approval card showed Arabic and English together. */
    @Test fun approvalTextsShowOneLanguage() {
        val t = "الموافقة على إرسال عبارة البحث؟ / Approve sending this search query?"
        assertEquals("الموافقة على إرسال عبارة البحث؟", oneLanguage(t, arabic = true))
        assertEquals("Approve sending this search query?", oneLanguage(t, arabic = false))
        assertEquals("Approve opening this page?", oneLanguage("Approve opening this page?", arabic = true))
    }
}
