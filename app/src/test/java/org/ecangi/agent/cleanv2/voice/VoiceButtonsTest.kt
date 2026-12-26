package org.ecangi.agent.cleanv2.voice

import org.junit.Assert.assertEquals
import org.junit.Test

class VoiceButtonsTest {
    @Test fun theMicrophoneStateIsSaidAsItIs() {
        listOf(MicPhase.OPENING, MicPhase.LISTENING, MicPhase.HEARING).forEach {
            assertEquals(VoiceText.Key.MIC_OPEN, micState(it, refused = false))
        }
        assertEquals("closed while the last words are written",
            VoiceText.Key.MIC_CLOSED, micState(MicPhase.WRITING, false))
        assertEquals(VoiceText.Key.MIC_CLOSED, micState(MicPhase.OFF, false))
        assertEquals(VoiceText.Key.MIC_BLOCKED, micState(MicPhase.OFF, true))
    }
}
