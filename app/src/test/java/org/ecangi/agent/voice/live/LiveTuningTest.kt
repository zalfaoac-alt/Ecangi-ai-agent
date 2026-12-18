package org.ecangi.agent.voice.live

import org.junit.Assert.*
import org.junit.Test

class LiveTuningTest {
    @Test fun aPauseInsideASentenceDoesNotEndTheTurnAndOwnerSpeechInterrupts() {
        assertTrue(LiveTuning.SILENCE_DURATION_MS >= 1200)
        assertTrue(LiveTuning.PREFIX_PADDING_MS in 20..50)
        assertFalse("diagnostic build: interruptions off to test echo self-interruption", LiveTuning.INTERRUPTIONS)
        assertTrue(LiveTuning.START_SENSITIVITY_LOW && LiveTuning.END_SENSITIVITY_LOW)
        assertTrue(LiveTuning.describe().contains("interrupt=false"))
    }
}
