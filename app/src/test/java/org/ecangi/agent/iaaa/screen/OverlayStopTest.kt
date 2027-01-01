package org.ecangi.agent.iaaa.screen

import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class OverlayStopTest {
    @Before @After fun running() = ScreenPolicy.resume(byOwner = true)

    /** A screen reader presses without touching; before, that press did nothing while Eagle was working. */
    @Test fun aPressWithoutATouchStopsEagle() {
        OverlayStop.pressed()
        assertTrue(ScreenPolicy.stopped.get())
        OverlayStop.pressed()
        assertTrue("a second press never starts it again", ScreenPolicy.stopped.get())
    }

    @Test fun holdingOnlyGoesOnAfterAStop() {
        OverlayStop.held()
        assertFalse(ScreenPolicy.stopped.get())
        OverlayStop.pressed()
        OverlayStop.held()
        assertFalse(ScreenPolicy.stopped.get())
    }
}
