package org.ecangi.agent.cleanv2.voice

import android.speech.SpeechRecognizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VoiceInputTest {
    @Test fun errorCodesGiveTheRightMessage() {
        assertEquals(VoiceText.Key.NO_PERMISSION, VoiceInput.errorKey(SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS))
        assertEquals(VoiceText.Key.NOTHING_HEARD, VoiceInput.errorKey(SpeechRecognizer.ERROR_NO_MATCH))
        assertEquals(VoiceText.Key.NETWORK, VoiceInput.errorKey(SpeechRecognizer.ERROR_NETWORK))
        assertEquals(VoiceText.Key.BUSY, VoiceInput.errorKey(SpeechRecognizer.ERROR_RECOGNIZER_BUSY))
        assertEquals(VoiceText.Key.TRY_AGAIN, VoiceInput.errorKey(SpeechRecognizer.ERROR_AUDIO))
    }

    @Test fun ownerCancellationSaysNothing() {
        assertNull(VoiceInput.errorKey(SpeechRecognizer.ERROR_CLIENT))
    }
}
