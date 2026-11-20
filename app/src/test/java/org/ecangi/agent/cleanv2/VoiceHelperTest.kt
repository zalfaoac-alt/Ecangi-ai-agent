package org.ecangi.agent.cleanv2

import org.junit.Assert.*
import org.junit.Test

class VoiceHelperTest {
    @Test fun absentRecognitionIntentProducesNoTranscript() {
        assertNull(VoiceHelper.extractSpeechResult(null))
    }

    @Test fun recognitionPrefersArabic() {
        assertEquals("ar", VoiceHelper.ARABIC_LANGUAGE)
    }
}
