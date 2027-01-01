package org.ecangi.agent.iaaa.perf

import org.ecangi.agent.iaaa.perf.StartupClock.Start
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StartupClockTest {
    private var now = 1_000L
    private val clock = StartupClock(processAt = 1_000) { now }

    @Test fun `opening Eagle is timed from the birth of its process`() {
        now = 1_400; clock.windowCreated(); clock.processReady()
        now = 2_300
        assertEquals(Start(cold = true, ms = 1_300), clock.usable())
        assertNull("counted once", clock.usable())
    }

    @Test fun `opening it again is timed from the window`() {
        clock.windowCreated(); now = 1_900; clock.usable()
        now = 9_000; clock.windowCreated(); now = 9_250
        assertEquals(Start(cold = false, ms = 250), clock.usable())
    }

    @Test fun `a process born for a reminder does not make his opening look hours long`() {
        now = 1_200; clock.processReady()
        now = 7_200_000; clock.windowCreated(); now += 400
        assertEquals(Start(cold = false, ms = 400), clock.usable())
    }

    @Test fun `left before it was ready is no measure`() {
        clock.windowCreated(); clock.left()
        now = 60_000
        assertNull(clock.usable())
        clock.windowCreated(); now = 60_300
        assertEquals(Start(cold = false, ms = 300), clock.usable())
    }
}
