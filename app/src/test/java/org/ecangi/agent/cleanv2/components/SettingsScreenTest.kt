package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.cleanv2.speaking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class SettingsScreenTest {
    @Test fun everyPartHasItsOwnNameAndTag() {
        listOf("ar", "en", "fr").forEach { language -> speaking(language) {
            assertEquals(SettingsPart.entries.size, SettingsPart.entries.map { it.title }.toSet().size)
        } }
        assertEquals(SettingsPart.entries.size, SettingsPart.entries.map { it.tag }.toSet().size)
        assertEquals("Look and language", speaking("en") { SettingsPart.LOOK.title })
    }

    /** UI-11: the side menu holds daily things only; a setting put back there is noticed. */
    @Test fun theSideMenuHoldsNoSettings() {
        val menu = java.io.File("src/main/java/org/ecangi/agent/cleanv2/components/EagleDrawer.kt").readText()
        listOf("TextSize", "QuietHours", "StrictLocal", "themeEntry", "voiceEntry", "noticeEntry", "formatEntries")
            .forEach { assertFalse(it, menu.contains(it)) }
    }
}
