package org.ecangi.agent.cleanv2.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceOutputMoreTest {
    @Test fun blankTextGivesNoPieces() {
        assertTrue(VoiceOutput.chunks("").isEmpty())
        assertTrue(VoiceOutput.chunks("   \n ").isEmpty())
    }

    @Test fun textWithinTheLimitIsTrimmedAndKeptWhole() {
        assertEquals(listOf("Hello world."), VoiceOutput.chunks("  Hello world.  ", 20))
        assertEquals(listOf("x".repeat(20)), VoiceOutput.chunks("x".repeat(20), 20))
    }

    @Test fun aParagraphBreakIsPreferredCutPoint() {
        val text = "a".repeat(12) + "\n\n" + "b".repeat(10)
        assertEquals(listOf("a".repeat(12), "b".repeat(10)), VoiceOutput.chunks(text, 20))
    }

    @Test fun aSentenceEndStaysWithItsSentence() {
        assertEquals(listOf("Hello world.", "Second sentence here"),
            VoiceOutput.chunks("Hello world. Second sentence here", 20))
    }

    @Test fun anArabicQuestionMarkStaysWithItsSentence() {
        val text = "x".repeat(12) + "؟ " + "y".repeat(12)
        assertEquals(listOf("x".repeat(12) + "؟", "y".repeat(12)), VoiceOutput.chunks(text, 20))
    }

    @Test fun withoutSentenceEndsTheCutFallsOnTheLastSpace() {
        assertEquals(listOf("aaaa bbbb cccc dddd", "eeee ffff"),
            VoiceOutput.chunks("aaaa bbbb cccc dddd eeee ffff", 20))
    }

    @Test fun aWordLongerThanTheLimitIsCutHard() {
        assertEquals(listOf(20, 20, 5), VoiceOutput.chunks("x".repeat(45), 20).map { it.length })
    }

    @Test fun aBreakInTheFirstHalfIsIgnored() {
        assertEquals(listOf("ab cdefghijklmnopqrs", "tuvwxyz"),
            VoiceOutput.chunks("ab cdefghijklmnopqrstuvwxyz", 20))
    }

    @Test fun theDefaultLimitSplitsVeryLongAnswersWithoutLosingWords() {
        val text = (1..3000).joinToString(" ") { "word$it" }
        val parts = VoiceOutput.chunks(text)
        assertTrue(parts.size > 1)
        assertTrue(parts.all { it.length <= VoiceOutput.MAX_CHUNK })
        assertEquals(text, parts.joinToString(" "))
    }
}
