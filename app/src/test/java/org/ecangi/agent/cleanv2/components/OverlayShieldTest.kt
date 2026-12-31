package org.ecangi.agent.cleanv2.components

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.ecangi.agent.cleanv2.components.OverlayShield.Way
import org.junit.Assert.assertEquals
import org.junit.Test

class OverlayShieldTest {
    private var hidden = 0
    private var ignored = 0
    private fun put(api: Int, hide: () -> Unit = { hidden++ }) = OverlayShield.put(api, hide) { ignored++ }

    @Test fun newerPhonesTakeOtherWindowsAwayAndHisTouchStillCounts() {
        assertEquals(Way.HIDDEN, put(31))
        assertEquals(Way.HIDDEN, put(35))
        assertEquals(2 to 0, hidden to ignored)
    }

    @Test fun anOlderPhoneIgnoresATouchThroughAnotherWindow() {
        assertEquals(Way.TOUCH_IGNORED, put(30))
        assertEquals(0 to 1, hidden to ignored)
    }

    @Test fun aRefusalIsNeverLeftWithoutProtection() {
        assertEquals(Way.TOUCH_IGNORED, put(35) { throw SecurityException("refused") })
        assertEquals(0 to 1, hidden to ignored)
    }

    @Test fun aWindowOverOnlyPartOfTheQuestionStopsTheTouchToo() {
        assertTrue(UncoveredTouch.covered(android.view.MotionEvent.FLAG_WINDOW_IS_PARTIALLY_OBSCURED))
        assertTrue(UncoveredTouch.covered(android.view.MotionEvent.FLAG_WINDOW_IS_OBSCURED))
        assertFalse(UncoveredTouch.covered(0))
    }
}
