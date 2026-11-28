package org.ecangi.agent.cleanv2

import org.junit.Assert.*
import org.junit.Test

class InterruptCaptureTest {
    @Test fun shortCommandKeepsSamplesThatArrivedBeforeTheTrigger() {
        val capture = InterruptCapture(leadFrames = 3, silenceFrames = 2)
        fun feed(sample: Short, speech: Boolean, trigger: Boolean = false) =
            capture.frame(shortArrayOf(sample), 1, speech, trigger)
        assertNull(feed(50, false))
        assertNull(feed(51, true))
        assertEquals(InterruptCapture.Event.Started, feed(52, true, true))
        assertNull(feed(53, true))
        assertNull(feed(0, false))
        val clip = feed(0, false) as InterruptCapture.Event.Complete
        assertArrayEquals(PreRoll.bytes(shortArrayOf(50, 51, 52, 53, 0, 0)), clip.pcm)
    }

    @Test fun longCaptureFailsWithoutPublishingATruncatedRequest() {
        val capture = InterruptCapture(limit = 2)
        val frame = shortArrayOf(1)
        capture.frame(frame, 1, speech = true, trigger = true)
        assertNull(capture.frame(frame, 1, speech = true, trigger = false))
        assertEquals(InterruptCapture.Event.TooLong, capture.frame(frame, 1, speech = true, trigger = false))
    }

    @Test fun backgroundNoiseWithNoTriggerNeverYieldsAClip() {
        val capture = InterruptCapture()
        repeat(2_000) {
            assertNull(capture.frame(shortArrayOf(500), 1, speech = false, trigger = false))
        }
    }
}
