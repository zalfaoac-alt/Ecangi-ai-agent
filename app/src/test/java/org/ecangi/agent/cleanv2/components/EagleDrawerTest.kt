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
}
