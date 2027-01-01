package org.ecangi.agent.cleanv2.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceTextTest {
    @Test fun everyTextExistsInEveryLanguage() {
        for (lang in listOf("ar", "en", "fr")) for (key in VoiceText.Key.values())
            assertTrue("$lang $key", VoiceText.text(key, lang).isNotBlank())
    }

    @Test fun recognitionTagsFollowTheAppLanguage() {
        assertEquals("ar-LB", VoiceText.recognitionTag("ar"))
        assertEquals("fr-FR", VoiceText.recognitionTag("fr"))
        assertEquals("en-US", VoiceText.recognitionTag("en"))
    }

    @Test fun speechLanguageFollowsTheTextNotJustTheApp() {
        assertEquals("ar", VoiceText.speechTag("مرحبا بك في إيجل", "en"))
        assertEquals("en", VoiceText.speechTag("The meeting is at noon", "ar"))
        assertEquals("fr", VoiceText.speechTag("The meeting is at noon", "fr"))
    }

    @Test fun speechTextHasNoMarksCitationsOrLinks() {
        val spoken = VoiceText.forSpeech("**الدولار** 89500 [1] انظر https://example.com/a")
        assertFalse(spoken.contains("*"))
        assertFalse(spoken.contains("[1]"))
        assertFalse(spoken.contains("http"))
        assertTrue(spoken.contains("89500"))
    }

    @Test fun dictationIsAddedAfterTypedText() {
        assertEquals("مرحبا بك", VoiceText.mergeDictation("مرحبا", "بك"))
        assertEquals("بك", VoiceText.mergeDictation("", "بك"))
        assertEquals("مرحبا", VoiceText.mergeDictation("مرحبا", "  "))
    }

    @Test fun readingSpeedCyclesAndStaysInRange() {
        assertEquals(1.25f, VoiceText.nextRate(1.0f), 0.001f)
        assertEquals(0.75f, VoiceText.nextRate(1.5f), 0.001f)
        assertEquals(2.0f, VoiceText.clampRate(9f), 0.001f)
        assertEquals(0.5f, VoiceText.clampRate(0.1f), 0.001f)
    }

    @Test fun damagedSpeedSettingCannotSendNaNToTheSpeaker() {
        org.junit.Assert.assertEquals(1f, VoiceText.clampRate(Float.NaN), 0f)
        org.junit.Assert.assertTrue(VoiceText.clampRate(Float.POSITIVE_INFINITY).isFinite())
    }

    @Test fun arbitrarySavedSpeedCyclesToTheImmediateNextPreset() {
        assertEquals(0.75f, VoiceText.nextRate(0.55f), 0.001f)
        assertEquals(1.0f, VoiceText.nextRate(0.8f), 0.001f)
        assertEquals(1.5f, VoiceText.nextRate(1.4f), 0.001f)
        assertEquals(0.75f, VoiceText.nextRate(1.8f), 0.001f)
        assertEquals(1.25f, VoiceText.nextRate(Float.NaN), 0.001f)
    }

}
