package org.ecangi.agent.cleanv2.voice

import org.junit.Assert.assertEquals
import org.junit.Test

class VoiceControlsTest {
    @Test fun statusLineIsSetAndCleared() {
        VoiceControls.set("x")
        assertEquals("x", VoiceControls.message.value)
        VoiceControls.set("")
        assertEquals("", VoiceControls.message.value)
    }
}
