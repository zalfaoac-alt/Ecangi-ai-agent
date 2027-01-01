package org.ecangi.agent.cleanv2.voice

import android.speech.SpeechRecognizer
import org.junit.Assert.assertEquals
import org.junit.Test

class VoiceInputMoreTest {
    @Test fun silenceAndNoMatchBothMeanNothingWasHeard() {
        assertEquals(VoiceText.Key.NOTHING_HEARD, VoiceInput.errorKey(SpeechRecognizer.ERROR_SPEECH_TIMEOUT))
        assertEquals(VoiceText.Key.NOTHING_HEARD, VoiceInput.errorKey(SpeechRecognizer.ERROR_NO_MATCH))
    }

    @Test fun everyNetworkFailureGivesTheNetworkMessage() {
        assertEquals(VoiceText.Key.NETWORK, VoiceInput.errorKey(SpeechRecognizer.ERROR_NETWORK_TIMEOUT))
        assertEquals(VoiceText.Key.NETWORK, VoiceInput.errorKey(SpeechRecognizer.ERROR_SERVER))
        assertEquals(VoiceText.Key.NETWORK, VoiceInput.errorKey(SpeechRecognizer.ERROR_NETWORK))
    }

    @Test fun aLanguageThePhoneDoesNotKnowAndTooManyRequestsAreNamed() {
        assertEquals(setOf(VoiceText.Key.NO_LANGUAGE), listOf(12, 13).map(VoiceInput::errorKey).toSet())
        assertEquals(VoiceText.Key.BUSY, VoiceInput.errorKey(10))
    }

    @Test fun unknownCodesAskTheOwnerToTryAgain() {
        assertEquals(VoiceText.Key.TRY_AGAIN, VoiceInput.errorKey(SpeechRecognizer.ERROR_AUDIO))
        assertEquals(VoiceText.Key.TRY_AGAIN, VoiceInput.errorKey(9999))
        assertEquals(VoiceText.Key.TRY_AGAIN, VoiceInput.errorKey(-1))
    }
}
