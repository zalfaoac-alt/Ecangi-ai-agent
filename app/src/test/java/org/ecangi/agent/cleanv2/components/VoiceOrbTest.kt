package org.ecangi.agent.cleanv2.components

import org.junit.Assert.assertEquals
import org.junit.Test

class VoiceOrbTest {
    @Test fun loudnessIsScaledFromAndroidsDecibelRange() {
        assertEquals(0f, VoiceLevel.normalize(-5f))
        assertEquals(0f, VoiceLevel.normalize(-2f))
        assertEquals(0.5f, VoiceLevel.normalize(4f), 0.001f)
        assertEquals(1f, VoiceLevel.normalize(15f))
    }

    @Test fun eaglesVoiceWinsOverTheMicrophoneAndNothingShowsWhenSilent() {
        assertEquals(OrbMode.SPEAKING, orbMode(listening = true, speaking = true))
        assertEquals(OrbMode.LISTENING, orbMode(listening = true, speaking = false))
        assertEquals(OrbMode.IDLE, orbMode(listening = false, speaking = false))
    }
}
