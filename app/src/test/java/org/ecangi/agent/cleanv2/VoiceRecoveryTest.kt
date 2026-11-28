package org.ecangi.agent.cleanv2

import android.speech.SpeechRecognizer
import org.ecangi.agent.cleanv2.VoiceReadinessReport.Advice
import org.junit.Assert.*
import org.junit.Test

class VoiceRecoveryTest {
    @Test fun unsupportedLanguageAndMissingPackGiveDifferentOwnerActions() {
        assertEquals(Advice.CHOOSE_LANGUAGE, VoiceRecovery.advice(SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED))
        assertEquals(Advice.DOWNLOAD, VoiceRecovery.advice(SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE))
        assertEquals(Advice.ENGINE, VoiceRecovery.advice(ContinuousRecognizer.LOCAL_UNAVAILABLE))
        assertFalse(VoiceRecovery.retryLocal(SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED, 1))
        assertFalse(VoiceRecovery.retryLocal(SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE, 1))
    }

    @Test fun onlyTwoTransientRetriesAreAllowedAndNetworkFailureDoesNotRetryLocal() {
        val busy = SpeechRecognizer.ERROR_RECOGNIZER_BUSY
        assertTrue(VoiceRecovery.retryLocal(busy, 1))
        assertTrue(VoiceRecovery.retryLocal(busy, 2))
        assertFalse(VoiceRecovery.retryLocal(busy, 3))
        assertFalse(VoiceRecovery.retryLocal(SpeechRecognizer.ERROR_NETWORK, 1))
    }
}
