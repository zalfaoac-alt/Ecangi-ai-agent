package org.ecangi.agent.cleanv2.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeechLanguagesTest {
    private val known = listOf("en-US", "ar_EG", "ar-LB")

    @Test fun theSameCountryIsPreferredThenTheSameLanguage() {
        assertEquals("ar-LB", SpeechLanguages.pick("ar-LB", known))
        assertEquals("ar-EG", SpeechLanguages.pick("ar-LB", listOf("en-US", "ar_EG")))
        assertEquals("without a list the wish itself is used", "ar-LB", SpeechLanguages.pick("ar-LB", emptyList()))
        assertEquals("fr-FR", SpeechLanguages.pick("fr-FR", known))
    }

    @Test fun aLanguageIsCalledUnknownOnlyWhenThePhoneGaveItsList() {
        assertTrue(SpeechLanguages.understands("ar-LB", known))
        assertFalse(SpeechLanguages.understands("fr-FR", known))
        assertTrue(SpeechLanguages.understands("fr-FR", emptyList()))
    }

    @Test fun aGuessedLanguageCountsOnlyWhenSureAndReadable() {
        assertEquals("fr", SpeechLanguages.detected("fr" to 0.9f))
        assertNull(SpeechLanguages.detected("fr" to 0.3f))
        assertNull(SpeechLanguages.detected("de" to 0.99f))
        assertNull(SpeechLanguages.detected(null))
    }
}
