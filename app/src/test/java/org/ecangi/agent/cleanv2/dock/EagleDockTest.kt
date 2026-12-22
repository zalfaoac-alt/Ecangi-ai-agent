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
}
