package org.ecangi.agent.cleanv2

import org.junit.Assert.assertNull
import org.junit.Test

class VoicePlaybackTest {
    @Test fun unsupportedLanguageDoesNotFallBackToAnotherLanguage() {
        assertNull(TtsManager.voiceTag("fr-FR", listOf("ar-LB", "en-US")))
    }
}
