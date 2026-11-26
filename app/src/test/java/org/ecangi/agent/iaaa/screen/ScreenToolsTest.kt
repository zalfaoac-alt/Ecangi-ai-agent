package org.ecangi.agent.iaaa.screen

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ScreenToolsTest {
    private fun code(s: String?) = JSONObject(s!!).getJSONObject("error").getString("code")

    @Test fun stopWinsOverEverything() = assertEquals("STOPPED_BY_OWNER", code(ScreenTools.guardFor(true, true, "com.whatsapp")))

    @Test fun serviceMustBeEnabled() = assertEquals("UNAVAILABLE", code(ScreenTools.guardFor(false, false, "")))

    @Test fun blockedAppsAreRefused() = assertEquals("PERMISSION_DENIED", code(ScreenTools.guardFor(false, true, "com.mybank.app")))

    @Test fun normalAppsMayBeControlled() = assertNull(ScreenTools.guardFor(false, true, "com.google.android.apps.photos"))

    @Test fun toolNamesAreValidForTheModuleRegistry() {
        assertEquals(7, ScreenTools.NAMES.toSet().size)
        assertTrue(ScreenTools.NAMES.all { it.matches(Regex("[a-zA-Z0-9_]{1,80}")) })
    }
}
