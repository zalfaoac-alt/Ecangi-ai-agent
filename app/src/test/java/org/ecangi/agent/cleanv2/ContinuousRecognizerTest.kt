package org.ecangi.agent.cleanv2

import android.speech.SpeechRecognizer
import org.junit.Assert.*
import org.junit.Test

class ContinuousRecognizerTest {
    @Test fun pausesNeverEndListening() {
        assertTrue(ContinuousRecognizer.shouldRestart(SpeechRecognizer.ERROR_NO_MATCH))
        assertTrue(ContinuousRecognizer.shouldRestart(SpeechRecognizer.ERROR_SPEECH_TIMEOUT))
        assertTrue(ContinuousRecognizer.isSilence(SpeechRecognizer.ERROR_SPEECH_TIMEOUT))
    }

    @Test fun missingPermissionEndsListening() {
        assertFalse(ContinuousRecognizer.shouldRestart(SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS))
        assertFalse(ContinuousRecognizer.isSilence(SpeechRecognizer.ERROR_CLIENT))
    }

    @Test fun speechIsAddedAfterTheTextAlreadyWritten() {
        assertEquals("أريد أن", ContinuousRecognizer.append("", " أريد أن "))
        assertEquals("أريد أن أسأل عن العمل", ContinuousRecognizer.append("أريد أن", "أسأل عن العمل"))
        assertEquals("نص", ContinuousRecognizer.append("نص", "  "))
    }

    @Test fun refusedOnDeviceOrLanguageRequestsHaveAFallback() {
        assertTrue(ContinuousRecognizer.fallsBack(13))
        assertTrue(ContinuousRecognizer.fallsBack(SpeechRecognizer.ERROR_SERVER))
        assertTrue(ContinuousRecognizer.isLanguage(12))
        assertFalse(ContinuousRecognizer.isLanguage(SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS))
    }

    @Test fun lebaneseFirstThenArabicThenThePhonesLanguage() {
        assertEquals("ar", ContinuousRecognizer.nextLanguage("ar-LB"))
        assertNull(ContinuousRecognizer.nextLanguage("ar"))
    }
}
