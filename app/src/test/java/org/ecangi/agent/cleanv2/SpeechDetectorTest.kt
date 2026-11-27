package org.ecangi.agent.cleanv2

import org.junit.Assert.assertEquals
import org.junit.Test

class SpeechDetectorTest {
    @Test fun theDetectorReadsTheSameFramesAsBargeIn() = assertEquals(BargeIn.RATE / 50, SpeechDetector.FRAME)
}
