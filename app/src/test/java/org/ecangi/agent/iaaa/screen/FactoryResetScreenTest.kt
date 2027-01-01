package org.ecangi.agent.iaaa.screen

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FactoryResetScreenTest {
    private class Node(val id: String?, vararg val children: Node)

    private val settings = "com.android.settings"
    private fun shows(app: String, root: Node) =
        FactoryResetScreen.shows(app, root, Node::id) { it.children.toList() }

    @Test fun theResetPagesAreKnownByAndroidsOwnNamesInAnyLanguage() {
        for (id in listOf("main_clear_scrollview", "execute_master_clear", "execute_main_clear", "setup_wizard_layout"))
            assertTrue(id, shows(settings, Node(null, Node("$settings:id/list"), Node(null, Node("$settings:id/$id")))))
    }

    @Test fun ordinarySettingsAndOtherAppsStayUsable() {
        assertFalse(shows(settings, Node("$settings:id/settings_homepage_container", Node("$settings:id/title"))))
        assertFalse(shows("com.example", Node("com.example:id/execute_master_clear")))
        assertFalse(FactoryResetScreen.mark(settings, "Erase all data"))
        assertFalse(FactoryResetScreen.mark(settings, null))
    }

    @Test fun aSettingsPageTooLargeToCheckIsLeftToTheOwner() {
        assertTrue(shows(settings, Node(null, *Array(2_001) { Node(null) })))
    }
}
