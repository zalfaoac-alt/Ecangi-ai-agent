package org.ecangi.agent.cleanv2

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceSpeedTest {
    @Test fun theDefaultIsCalmerThanAndroidsNormalSpeech() {
        assertEquals(VoiceSpeed.Level.NORMAL, VoiceSpeed.level(null))
        assertEquals(VoiceSpeed.Level.NORMAL, VoiceSpeed.level("WARP"))
        assertTrue(VoiceSpeed.Level.NORMAL.rate < 1f)
        assertTrue(VoiceSpeed.Level.SLOW.rate < VoiceSpeed.Level.NORMAL.rate)
    }

    @Test fun theMenuCyclesSlowNormalFast() {
        assertEquals(VoiceSpeed.Level.NORMAL, VoiceSpeed.next(VoiceSpeed.Level.SLOW))
        assertEquals(VoiceSpeed.Level.FAST, VoiceSpeed.next(VoiceSpeed.Level.NORMAL))
        assertEquals(VoiceSpeed.Level.SLOW, VoiceSpeed.next(VoiceSpeed.Level.FAST))
    }
}
