package org.ecangi.agent.cleanv2.components

import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkButtonsTest {
    @Test fun stoppedIsSaidOnlyWhenItReallyStopped() {
        assertTrue("stopped" in stopAnswer(true).lowercase())
        assertNotEquals(stopAnswer(true), stopAnswer(false))
        assertTrue("again" in stopAnswer(false).lowercase())
    }
}
