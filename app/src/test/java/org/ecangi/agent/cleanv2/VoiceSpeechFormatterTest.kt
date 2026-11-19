package org.ecangi.agent.cleanv2

import org.junit.Assert.*
import org.junit.Test

class VoiceSpeechFormatterTest {
    @Test fun keepsArabicConclusionAndRemovesRawMarkdown() {
        val input = "# الخلاصة\n**النتيجة:** [المصدر](https://example.com/data) موثّق.\n| المصدر | السعر |\n| --- | --- |\n| مثال | 5 |"
        val spoken = VoiceSpeechFormatter.toSpeech(input)
        assertTrue(spoken.contains("الخلاصة"))
        assertTrue(spoken.contains("المصدر"))
        assertTrue(spoken.contains("النتيجة"))
        assertFalse(spoken.contains("https://"))
        assertFalse(spoken.contains("السعر"))
        assertFalse(spoken.contains("**"))
    }
    @Test fun spokenAnswerIsBoundedWhileWrittenAnswerIsUnchanged() {
        val full = "This is the result. ".repeat(500)
        val spoken = VoiceSpeechFormatter.toSpeech(full)
        assertTrue(spoken.length < 2800)
        assertEquals(500, full.split("This is the result.").size - 1)
        assertEquals("", VoiceSpeechFormatter.toSpeech(""))
    }
    @Test fun formatsLinksAsNaturalLanguage() {
        assertEquals("Read report and check sources.",
            VoiceSpeechFormatter.toSpeech(
                "Read [report](https://example.com/doc) and check **sources**."))
    }
}
