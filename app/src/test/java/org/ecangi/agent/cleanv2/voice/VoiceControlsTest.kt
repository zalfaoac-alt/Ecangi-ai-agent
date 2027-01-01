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

    @Test fun everyMicrophoneStateHasItsLineAndAClosedOneHasNone() {
        MicPhase.entries.forEach { phase ->
            VoiceControls.show(phase, "ar")
            assertEquals(phase, VoiceControls.phase.value)
            assertEquals(phase == MicPhase.OFF, VoiceControls.message.value.isEmpty())
        }
        assertEquals(MicPhase.entries.size, MicPhase.entries.map { VoiceText.line(it, "fr") }.toSet().size)
    }

    @Test fun aProblemStaysUntilHeTypesOrTriesAgain() {
        VoiceControls.fail(VoiceText.Key.NETWORK, "en")
        assertEquals(VoiceText.Key.NETWORK, VoiceControls.problem.value)
        assertEquals(VoiceText.text(VoiceText.Key.NETWORK, "en"), VoiceControls.message.value)
        VoiceControls.typed()
        assertEquals(null, VoiceControls.problem.value)
        assertEquals("", VoiceControls.message.value)
    }

    @Test fun typingDoesNotHideAnOpenMicrophone() {
        VoiceControls.show(MicPhase.LISTENING, "en")
        VoiceControls.typed()
        assertEquals(VoiceText.text(VoiceText.Key.LISTENING, "en"), VoiceControls.message.value)
        VoiceControls.show(MicPhase.OFF, "en")
    }
}
