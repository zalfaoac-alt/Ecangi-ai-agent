package org.ecangi.agent.cleanv2.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VoiceGateTest {
    private val fine = VoiceGate.State(permitted = true, recognizer = true, strictLocal = false,
        onPhone = false, inCall = false)

    @Test fun theMicrophoneOpensOnlyWhenEveryConditionHolds() {
        assertNull(VoiceGate.refusal(fine))
        assertEquals(VoiceText.Key.NO_PERMISSION, VoiceGate.refusal(fine.copy(permitted = false, recognizer = false)))
        assertEquals(VoiceText.Key.NO_RECOGNIZER, VoiceGate.refusal(fine.copy(recognizer = false)))
        assertEquals(VoiceText.Key.IN_CALL, VoiceGate.refusal(fine.copy(inCall = true)))
    }

    @Test fun strictLocalModeNeedsARecognizerOnThePhone() {
        assertEquals(VoiceText.Key.NOT_ON_PHONE, VoiceGate.refusal(fine.copy(strictLocal = true)))
        assertNull(VoiceGate.refusal(fine.copy(strictLocal = true, onPhone = true)))
    }
}
