package org.ecangi.agent.cleanv2

import org.junit.Assert.*
import org.junit.Test

class VoiceInputSessionTest {
    @Test fun cancelledRecognitionCannotDeliverLateResult() {
        val state = ReadAloudState()
        val controller = StopController()
        val old = state.begin()
        controller.register("voice") { state.stop() }
        controller.stop()
        assertFalse(state.finish(old))
        val next = state.begin()
        assertFalse(state.finish(old))
        assertTrue(state.finish(next))
    }

    @Test fun unavailableRecognitionSelectsLocalizedMessageInsteadOfStarting() {
        assertEquals(org.ecangi.agent.R.string.voice_recognition_unavailable,
            VoiceInputSession.recognitionUnavailable(false))
        assertNull(VoiceInputSession.recognitionUnavailable(true))
    }
}
