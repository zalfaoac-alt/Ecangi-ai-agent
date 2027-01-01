package org.ecangi.agent.iaaa.screen

import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class ScreenPermitTest {
    private fun code(s: String?) = s?.let { JSONObject(it).getJSONObject("error").getString("code") }

    /** The tools' own path up to the dispatch: what [permit] still allows on a connected, ordinary app. */
    private fun dispatch(permit: ScreenPermit): Pair<String?, Boolean> {
        var dispatched = false
        val error = ScreenTools.dispatchChecked({ this }, { "com.android.settings" },
            { on, app -> ScreenTools.refusal(permit, on, app) }) { dispatched = true; true }
        return code(error) to dispatched
    }

    @After fun reset() { ScreenPolicy.moduleOff.set(false); ScreenPolicy.resume(byOwner = true) }

    @Test fun anOperationAdmittedBeforeASwitchOffIsNeverDispatched() {
        val permit = ScreenPermit.take()
        assertEquals(null to true, dispatch(permit))
        ScreenPermit.switchOff()
        assertEquals("SCREEN_CONTROL_OFF" to false, dispatch(permit))
    }

    @Test fun switchingBackOnAllowsNewWorkButNeverRevivesTheOld() {
        val old = ScreenPermit.take()
        ScreenPermit.switchOff()
        ScreenPolicy.moduleOff.set(false)   // what ScreenModule.start() does
        assertEquals("SCREEN_CONTROL_OFF" to false, dispatch(old))
        assertEquals(null to true, dispatch(ScreenPermit.take()))
    }

    @Test fun stopAndResumeEndTheOldOperationAndKeepTheirOwnReason() {
        val old = ScreenPermit.take()
        ScreenPolicy.stopAll(byOwner = true)
        assertEquals("STOPPED_BY_OWNER" to false, dispatch(old))
        ScreenPolicy.resume(byOwner = true)
        assertFalse(old.valid())
        assertFalse(dispatch(old).second)
        assertEquals(null to true, dispatch(ScreenPermit.take()))
    }

    @Test fun aValidPermitNeverOpensABlockedOrDisconnectedScreen() {
        val permit = ScreenPermit.take()
        assertEquals(ScreenTools.MONEY_APP, code(ScreenTools.refusal(permit, true, "com.mybank.app")))
        assertEquals("UNAVAILABLE", code(ScreenTools.refusal(permit, false, "")))
    }
}
