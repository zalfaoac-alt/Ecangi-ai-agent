package org.ecangi.agent.cleanv2.voice

import android.provider.Settings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceBarTest {
    private fun marked(now: ReadingNow) = VoiceBar.caption(now).run {
        spanStyles.single().let { text.substring(it.start, it.end) }
    }

    @Test fun theWordBeingHeardIsMarked() =
        assertEquals("beta", marked(ReadingNow("m", true, "alpha beta gamma", 6..9, 1, 1)))

    @Test fun inALongSentenceTheHeardWordIsAlwaysInView() {
        val text = (1..200).joinToString(" ") { "word$it" }
        listOf("word1", "word77", "word200").forEach { word ->
            val at = Regex("\\b$word\\b").find(text)!!.range
            val now = ReadingNow("m", true, text, at, 1, 1)
            assertEquals(word, marked(now))
            assertTrue(VoiceBar.caption(now).text.length <= 120)
        }
    }

    @Test fun withoutAWordOrWithAWrongPlaceTheSentenceIsShownPlain() {
        assertEquals("alpha", VoiceBar.caption(ReadingNow("m", true, "alpha")).text)
        assertTrue(VoiceBar.caption(ReadingNow("m", true, "alpha", 2..50)).spanStyles.isEmpty())
    }

    @Test fun eachProblemOpensTheScreenThatPutsItRight() {
        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, VoiceBar.repair(VoiceText.Key.NO_PERMISSION, 34))
        assertEquals(VoiceBar.SPEAKING, VoiceBar.repair(VoiceText.Key.NO_VOICE, 34))
        assertEquals(Settings.ACTION_VOICE_INPUT_SETTINGS, VoiceBar.repair(VoiceText.Key.NO_LANGUAGE, 34))
        assertEquals(Settings.Panel.ACTION_VOLUME, VoiceBar.repair(VoiceText.Key.VOLUME_OFF, 34))
        assertNull("older phones have no such panel", VoiceBar.repair(VoiceText.Key.VOLUME_OFF, 28))
        assertNull(VoiceBar.repair(VoiceText.Key.NETWORK, 34))
        assertNull(VoiceBar.repair(null, 34))
    }
}
