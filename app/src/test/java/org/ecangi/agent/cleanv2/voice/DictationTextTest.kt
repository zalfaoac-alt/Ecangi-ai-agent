package org.ecangi.agent.cleanv2.voice

import org.junit.Assert.assertEquals
import org.junit.Test

class DictationTextTest {
    /** A message box: what is written comes back as its text. */
    private class Box(var text: String) {
        val dictation = DictationText(text)
        fun hear(words: String, final: Boolean = false): String {
            text = dictation.next(text, words, final); return text
        }
    }

    @Test fun eachVersionOfTheSentenceReplacesTheOneBefore() {
        val box = Box("أهلاً")
        assertEquals("أهلاً أريد", box.hear("أريد"))
        assertEquals("أهلاً أريد موعداً", box.hear("أريد موعداً"))
        assertEquals("أهلاً أريد موعداً غداً", box.hear("أريد موعداً غداً", final = true))
        assertEquals("أهلاً أريد موعداً غداً شكراً", box.hear("شكراً", final = true))
    }

    @Test fun whatHeTypedWhileSpeakingStaysAndNoWordIsWrittenTwice() {
        val box = Box("")
        box.hear("one two")
        box.text = "one two, corrected"
        assertEquals("one two, corrected three", box.hear("one two three"))
        assertEquals("one two, corrected three four", box.hear("one two three four", final = true))
        assertEquals("one two, corrected three four five", box.hear("five"))
    }

    @Test fun wordsHeDeletedDoNotComeBack() {
        val box = Box("")
        box.hear("wrong words")
        box.text = ""
        assertEquals("", box.hear("wrong words"))
        assertEquals("right", box.hear("wrong words right"))
    }

    @Test fun aBrokenSentenceStaysWhenTheRecognizerStartsAgain() {
        val box = Box("")
        box.hear("first part")
        box.dictation.settle()
        assertEquals("first part second part", box.hear("second part", final = true))
        assertEquals("second part", box.dictation.added)
    }
}
