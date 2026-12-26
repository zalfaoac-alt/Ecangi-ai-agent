package org.ecangi.agent.cleanv2.components

import org.junit.Assert.assertTrue
import org.junit.Test

/** The rows themselves are tried on a phone in SettingsScreenAcceptanceTest. */
class SettingRowsTest {
    /** UI-01, UI-04: a menu line is drawn in one place, so height, icon and spacing cannot drift apart. */
    @Test fun settingsScreenUsesOnlyTheSharedRows() {
        val screen = java.io.File("src/main/java/org/ecangi/agent/cleanv2/components/SettingsScreen.kt").readText()
        assertTrue("settingRow(" in screen && "settingSwitch(" in screen && "NavigationDrawerItem(" !in screen)
    }
}
