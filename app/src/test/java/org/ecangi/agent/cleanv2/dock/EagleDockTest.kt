package org.ecangi.agent.cleanv2.dock

import org.junit.Assert.assertTrue
import org.junit.Test

class EagleDockTest {
    @Test fun thePanelDeclinesConnectorActionsInTheOwnersLanguage() {
        for (lang in listOf("ar", "en", "fr"))
            assertTrue(EagleDockText.text(EagleDockText.Key.FULL_SCREEN, lang).isNotBlank())
    }

    @Test fun serviceOffMessageNamesTheAccessibilitySettings() {
        assertTrue(EagleDockText.text(EagleDockText.Key.SERVICE_OFF, "en").contains("Accessibility"))
        assertTrue(EagleDockText.text(EagleDockText.Key.SERVICE_OFF, "ar").contains("إمكانية الوصول"))
    }

    /** Stop in the floating window ends its own request; the night's work and the daily tasks go on. */
    @Test fun endingOneRequestNeverStopsTheRestOfEagle() {
        val callers = java.io.File("src/main/java").walkTopDown().filter { it.extension == "kt" }
            .filter { file -> file.readText().contains("ScreenPolicy.stopAll(byOwner = false)") }.map { it.name }
                .toList()
        assertTrue("$callers", callers.isEmpty())
    }
}
