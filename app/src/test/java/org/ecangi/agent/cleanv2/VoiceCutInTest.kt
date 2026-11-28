package org.ecangi.agent.cleanv2

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceCutInTest {
    @Test fun detectorNeedsVoiceAsWellAsLoudnessToInterrupt() {
        val detector = BargeIn.Vad(calibrationFrames = 0, window = 8, needed = 5)
        repeat(30) { assertFalse(detector.feed(90.0, voice = false)) }
        repeat(4) { assertFalse(detector.feed(90.0, voice = true)) }
        assertTrue(detector.feed(90.0, voice = true))
    }
}
