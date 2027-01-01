package org.ecangi.agent.cleanv2.voice

import org.ecangi.agent.cleanv2.speaking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VoiceDialogTest {
    @Test fun voicesAreNumbersHeCanHearNotEngineCodes() {
        assertEquals(listOf("the phone’s voice", "Voice 2"),
            speaking("en") { listOf(0, 2).map(VoiceDialog::voice) })
        assertEquals("صوت 2", speaking("ar") { VoiceDialog.voice(2) })
    }

    @Test fun theDictationLanguageFollowsEagleUntilHeChooses() {
        assertEquals("لغة Eagle", speaking("ar") { VoiceDialog.dictation(null) })
        assertEquals("Français", VoiceDialog.dictation("fr"))
    }

    @Test fun speedsAreShort() = assertEquals(
        listOf("×0.75", "×1", "×1.25", "×1.5"), VoiceText.RATES.map(VoiceDialog::speed))

    @Test fun aMissingLanguageIsSaidOnlyWhenThePhoneSaysSo() = speaking("en") {
        assertNull(VoiceDialog.unknown("ar", emptyList()))
        assertNull(VoiceDialog.unknown("ar", listOf("ar-EG")))
        assertEquals("Your phone’s speech service does not list this language: Français",
            VoiceDialog.unknown("fr", listOf("ar-EG")))
    }
}
