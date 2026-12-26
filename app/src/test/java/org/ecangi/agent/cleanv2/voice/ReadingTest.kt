package org.ecangi.agent.cleanv2.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadingTest {
    private val said = mutableListOf<Triple<String, String, Boolean>>()
    private val shown = mutableListOf<ReadingNow?>()
    private var silenced = 0
    private var failures = 0
    private var accepts = true
    private val speaker = object : Speaker {
        override fun say(text: String, utterance: String, flush: Boolean): Boolean {
            if (accepts) said += Triple(text, utterance, flush)
            return accepts
        }
        override fun silence() { silenced++ }
    }
    private fun reading(vararg sentences: String, id: String = "r1") =
        Reading(id, "m1", sentences.toList(), speaker, { shown += it }) { failures++ }

    @Test fun onlyTheSentenceHeardAndTheNextOneWaitInTheEngine() {
        val reading = reading("one", "two", "three", "four")
        reading.start()
        assertEquals(listOf("one"), said.map { it.first })
        reading.started("r1#0#0")
        assertEquals(listOf("one", "two"), said.map { it.first })
        reading.ended("r1#0#0", true); reading.started("r1#0#1")
        assertEquals(listOf("one", "two", "three"), said.map { it.first })
        assertEquals("only the first one clears the queue", listOf(true, false, false), said.map { it.third })
    }

    @Test fun theScreenShowsTheSentenceAndTheWordBeingHeard() {
        val reading = reading("first sentence", "second")
        reading.start()
        reading.started("r1#0#0")
        reading.range("r1#0#0", 6, 14)
        assertEquals(ReadingNow("m1", true, "first sentence", 6..13, 1, 2), shown.last())
        reading.started("r1#0#1")
        assertEquals(ReadingNow("m1", true, "second", null, 2, 2), shown.last())
        reading.ended("r1#0#1", true)
        assertNull(shown.last())
    }

    @Test fun afterAStopNothingIsSpokenOrShown() {
        val reading = reading("one", "two", "three")
        reading.start(); reading.started("r1#0#0")
        reading.stop()
        val before = said.size
        reading.started("r1#0#1"); reading.range("r1#0#1", 0, 2)
        reading.ended("r1#0#2", true)
        reading.ended("r1#0#1", false)
        reading.again()
        assertEquals(before, said.size)
        assertEquals(1, silenced)
        assertNull(shown.last())
        assertEquals(0, failures)
    }

    @Test fun messagesOfAnOlderReadingAreIgnored() {
        val reading = reading("one", "two", id = "r2")
        reading.start()
        reading.started("r1#0#0"); reading.ended("r1#0#1", true); reading.ended("r1#0#0", false)
        reading.started("nonsense")
        assertEquals(1, said.size)
        assertTrue(shown.isEmpty())
    }

    @Test fun anotherSpeedGoesOnFromTheWordHeWasHearing() {
        val reading = reading("alpha beta gamma", "next")
        reading.start(); reading.started("r1#0#0"); reading.range("r1#0#0", 6, 10)
        reading.again()
        assertEquals(Triple("beta gamma", "r1#1#0", true), said.last())
        reading.started("r1#0#1")  // still the old speed
        assertEquals(3, said.size)
        reading.started("r1#1#0"); reading.range("r1#1#0", 5, 10)
        assertEquals("gamma is the marked word", 11..15, shown.last()?.word)
        assertEquals("next", said.last().first)
        reading.started("r1#1#1")
        assertEquals("next", shown.last()?.text)
    }

    @Test fun aBrokenEngineEndsTheReadingAndSaysSoOnce() {
        val reading = reading("one", "two")
        reading.start(); reading.started("r1#0#0")
        reading.ended("r1#0#0", false); reading.ended("r1#0#1", false)
        assertEquals(1, failures)
        assertNull(shown.last())
        accepts = false
        reading("x").start()
        assertEquals(2, failures)
    }

    @Test fun marksAndSourceNumbersAreNotSpoken() = assertEquals(
        listOf("One is first here.", "Two comes after it.", "Three is the last one."),
        Reading.sentences(VoiceText.forSpeech("**One** is first here [1]. Two comes after it. Three is the last one.")))

    @Test fun sentencesKeepEveryWordInOrder() {
        val text = "السعر 3.5 دولار. هل تريد الشراء؟ نعم\n1. الأول هنا طويل كفاية\n2. الثاني"
        val parts = Reading.sentences(text)
        assertEquals("السعر 3.5 دولار.", parts.first())
        assertEquals(text.split(Regex("\\s+")), parts.joinToString(" ").split(" "))
        assertTrue(Reading.sentences("  \n ").isEmpty())
        assertEquals(listOf("قصير"), Reading.sentences("قصير"))
        assertTrue(Reading.sentences("x".repeat(9000)).all { it.length <= VoiceOutput.MAX_CHUNK })
    }
}
