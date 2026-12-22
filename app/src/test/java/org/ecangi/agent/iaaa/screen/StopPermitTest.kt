package org.ecangi.agent.iaaa.screen

import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicBoolean

class StopPermitTest {
    @Before fun ready() = ScreenPolicy.resume(byOwner = true)
    @After fun leaveReady() = ScreenPolicy.resume(byOwner = true)

    @Test fun aPermitWorksUntilTheNextStopAndNeverAgain() {
        val old = StopPermit.take()
        assertTrue(old { true })
        ScreenPolicy.stopAll(byOwner = true)
        assertFalse(old { true })
        val whileStopped = StopPermit.take()
        ScreenPolicy.resume(byOwner = true)
        assertFalse(old { true })
        assertFalse(whileStopped { true })
        assertTrue(StopPermit.take()() { true })
    }

    /** Stop then Resume, racing the last step: it may only win by running before Stop returned. */
    @Test fun stopThenResumeNeverLetsTheOldStepRunLater() = repeat(1_000) {
        val old = StopPermit.take()
        val go = CountDownLatch(1)
        val stopReturned = AtomicBoolean()
        val late = AtomicBoolean()
        val step = Thread { go.await(); old { late.set(stopReturned.get()); true } }.apply { start() }
        go.countDown()
        ScreenPolicy.stopAll(byOwner = true)
        stopReturned.set(true)
        ScreenPolicy.resume(byOwner = true)
        step.join()
        assertFalse(late.get())
    }
}
