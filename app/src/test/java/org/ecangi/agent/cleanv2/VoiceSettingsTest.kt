package org.ecangi.agent.cleanv2

import org.junit.Assert.*
import org.junit.Test

class VoiceSettingsTest {
    @Test fun aCompleteAnswerIsReadCompletely() {
        val long = (1..40).joinToString(" ") { "جملة رقم $it." }
        assertEquals(long, VoiceSettings.spoken(long, VoiceSettings.Answer.FULL))
        val short = VoiceSettings.spoken(long, VoiceSettings.Answer.SHORT)
        assertTrue(short.startsWith("جملة رقم 1. جملة رقم 2.")); assertTrue(short.endsWith("على الشاشة."))
        assertEquals("قصير.", VoiceSettings.spoken("قصير.", VoiceSettings.Answer.SHORT))
    }

    @Test fun heAlwaysKnowsWhereHisVoiceGoes() {
        assertTrue(VoiceSettings.label(VoiceSettings.Recognition.CLOUD, true).contains("Google"))
        assertTrue(VoiceSettings.label(VoiceSettings.Recognition.LOCAL, true).contains("لا يخرج"))
        assertTrue(VoiceSettings.label(VoiceSettings.Recognition.LOCAL, false).contains("غير متوفر"))
        assertNotNull(VoiceSettings.problem(ContinuousRecognizer.LOCAL_UNAVAILABLE))
        assertNotNull(VoiceSettings.problem(ContinuousRecognizer.LOCAL_LANGUAGE_MISSING))
        assertNull(VoiceSettings.problem(7))
    }
}
