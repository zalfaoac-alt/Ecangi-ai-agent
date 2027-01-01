package org.ecangi.agent.cleanv2.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TalkPanelTest {
    @Test fun everyMomentHasItsWordsAndItsButton() {
        (TalkPhase.entries - TalkPhase.OFF).forEach { assertTrue("$it", TalkWords.state(it).isNotBlank()) }
        listOf(TalkPhase.LISTENING, TalkPhase.THINKING, TalkPhase.SPEAKING, TalkPhase.PAUSED).forEach {
            assertNotNull("$it can always be interrupted", TalkWords.button(it, heard = false)) }
        assertNull("the card has the buttons", TalkWords.button(TalkPhase.ASKING, heard = false))
        assertTrue(TalkWords.button(TalkPhase.LISTENING, true) != TalkWords.button(TalkPhase.LISTENING, false))
    }

    @Test fun aTurnThatFailedSaysWhyInsteadOfReadingAnUnfinishedAnswer() {
        assertEquals("answer", TalkWords.ending(failed = false, answer = "answer", error = "not saved"))
        assertEquals("no connection", TalkWords.ending(failed = true, answer = "half", error = "no connection"))
        assertTrue(TalkWords.ending(failed = true, answer = null, error = "").isNotBlank())
    }
}
