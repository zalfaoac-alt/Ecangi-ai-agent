package org.ecangi.agent.iaaa.screen

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenToolsTest {
    private fun code(s: String?) = JSONObject(s!!).getJSONObject("error").getString("code")

    @Test fun stopWinsOverEverything() = assertEquals("STOPPED_BY_OWNER",
        code(ScreenTools.guardFor(true, true, "com.whatsapp")))

    @Test fun serviceMustBeEnabled() = assertEquals("UNAVAILABLE", code(ScreenTools.guardFor(false, false, "")))

    @Test fun aMoneyAppWaitsForHisYesAndAPasswordAppStaysClosed() {
        assertEquals(ScreenTools.MONEY_APP, code(ScreenTools.guardFor(false, true, "com.mybank.app")))
        val permit = ScreenPermit.take(ScreenRun()).apply { enter("com.mybank.app"); enter("com.x8bit.bitwarden") }
        assertNull(ScreenTools.guardFor(false, true, "com.mybank.app", permit))
        assertEquals(ScreenTools.MONEY_APP, code(ScreenTools.guardFor(false, true, "com.otherbank.app", permit)))
        assertEquals("PERMISSION_DENIED", code(ScreenTools.guardFor(false, true, "com.x8bit.bitwarden", permit)))
    }

    @Test fun normalAppsMayBeControlled() = assertNull(
        ScreenTools.guardFor(false, true, "com.google.android.apps.photos"))

    @Test fun toolNamesAreValidForTheModuleRegistry() {
        assertEquals(7, ScreenTools.NAMES.toSet().size)
        assertTrue(ScreenTools.NAMES.all { it.matches(Regex("[a-zA-Z0-9_]{1,80}")) })
    }
    @Test fun disconnectedServiceCannotDispatchAfterCapture() {
        val service = Any()
        var calls = 0
        var dispatched = false
        val error = ScreenTools.dispatchGuarded(
            current = { if (calls++ == 0) service else null },
            stopped = { false }, pkg = { "com.android.settings" },
            action = { dispatched = true; true }
        )
        assertEquals("UNAVAILABLE", code(error))
        assertFalse(dispatched)
    }

    @Test fun stoppedOrBlockedServiceCannotDispatch() {
        val service = Any()
        var dispatched = false
        val action: (Any) -> Boolean = { dispatched = true; true }
        assertEquals("STOPPED_BY_OWNER", code(ScreenTools.dispatchGuarded({ service }, { true },
            { "com.android.settings" }, action)))
        assertEquals(ScreenTools.MONEY_APP, code(ScreenTools.dispatchGuarded({ service }, { false },
            { "com.mybank.app" },
            action)))
        assertFalse(dispatched)
    }
}
