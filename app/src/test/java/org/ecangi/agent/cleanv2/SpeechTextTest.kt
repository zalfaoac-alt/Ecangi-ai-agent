package org.ecangi.agent.cleanv2

import org.junit.Assert.*
import org.junit.Test

class SpeechTextTest {
    @Test fun symbolsLinksAndEmojiAreNotRead() {
        val s = SpeechText.clean("**الدولار** اليوم 89,500 ليرة [1] 😀 https://example.com/x")
        assertFalse(s.contains("*")); assertFalse(s.contains("[")); assertFalse(s.contains("http")); assertFalse(s.contains("😀"))
        assertTrue(s.contains("89,500"))
    }

    @Test fun eachLanguageIsReadByItsOwnVoice() {
        val p = SpeechText.parts("ابحث عن The Lord of the Rings على Netflix")
        assertEquals(listOf("ar", "en", "ar", "en"), p.map { it.lang })
        assertEquals("fr", SpeechText.parts("Le prix est de 20 euros, c'est cher").single().lang)
        assertEquals(1, SpeechText.parts("الدولار اليوم 89,500 ليرة").size)   // numbers stay inside the sentence
    }

    @Test fun arabiziIsSpokenInArabic() {
        assertEquals("ar", SpeechText.parts(SpeechText.clean("kifak, shu 3am ta3mel?")).single().lang)
    }
}
