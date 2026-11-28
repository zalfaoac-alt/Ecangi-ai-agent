package org.ecangi.agent.cleanv2

import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class VoicePronunciationTest {
    @Test fun onlyRealStandaloneIsoDatesGetPronunciationHints() {
        val text = "من 2026-11-28، القيمة 44.50 LBP، رمز A2026-11-28 و2026-02-30"
        val hints = VoicePronunciation.dates(text)
        assertEquals(1, hints.size)
        assertEquals(LocalDate.of(2026, 11, 28), hints.single().date)
        assertEquals("2026-11-28", text.substring(hints.single().range))
    }

    @Test fun segmentationDoesNotChangeDecimalValuesOrTechnicalNames() {
        val text = "Total 42.50 USD. Run Core.API with 12.75 cm."
        assertEquals(text, SpeechText.chunks(text, max = 200).single())
    }
}
