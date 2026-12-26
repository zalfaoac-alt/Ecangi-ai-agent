package org.ecangi.agent.cleanv2.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DictationSessionTest {
    private var time = 0L
    private val waiting = mutableListOf<Pair<Long, () -> Unit>>()
    private val engines = mutableListOf<Fake>()
    private val phases = mutableListOf<MicPhase>()
    private val words = mutableListOf<String>()
    private val ends = mutableListOf<VoiceText.Key?>()

    private val merged = DictationText("")
    private var box = ""

    private inner class Fake : Recognizer {
        val asked = mutableListOf<Attempt>()
        var tell: (Heard) -> Unit = {}
        var finished = false
        var closed = false
        override fun listen(attempt: Attempt, tell: (Heard) -> Unit) { asked += attempt; this.tell = tell }
        override fun finish() { finished = true }
        override fun close() { closed = true }
    }

    private val out = object : DictationOut {
        override fun phase(phase: MicPhase) { phases += phase }
        override fun level(db: Float) = Unit
        override fun words(text: String, final: Boolean) {
            words += if (final) "$text." else text
            box = merged.next(box, text, final)
        }
        override fun newSentence() = merged.settle()
        override fun ended(problem: VoiceText.Key?) { ends += problem }
    }
    private val session = DictationSession(DictationPlan.attempts("ar-LB", false), { Fake().also(engines::add) },
        VoiceClock({ time }) { wait, work -> waiting += time + wait to work }, out)

    private fun pass(ms: Long) {
        val until = time + ms
        while (true) {
            val next = waiting.filter { it.first <= until }.minByOrNull { it.first } ?: break
            waiting.remove(next)
            time = maxOf(time, next.first)
            next.second()
        }
        time = until
    }

    private fun tell(heard: Heard, after: Long = 1_000) { pass(after); engines.last().tell(heard) }
    private fun words(text: String, final: Boolean, sure: Float? = null) = tell(Heard.Words(text, final, sure))
    private fun rounds() = engines.sumOf { it.asked.size }

    @Test fun aPauseNeverCutsHimOff() {
        session.start()
        tell(Heard.Ready)
        words("السلام", false)
        words("السلام عليكم", true)
        repeat(6) { tell(Heard.Failed(NO_MATCH), after = 6_000) }
        words("كيف الحال", true)
        assertTrue(session.active)
        assertEquals(listOf("السلام", "السلام عليكم.", "كيف الحال."), words)
        assertEquals(9, rounds())
        assertTrue(ends.isEmpty())
    }

    @Test fun aForgottenMicrophoneClosesByItself() {
        session.start()
        tell(Heard.Ready)
        repeat(20) { if (session.active) tell(Heard.Failed(SPEECH_TIMEOUT), after = 5_000) }
        assertFalse(session.active)
        assertTrue(engines.all { it.closed })
        assertEquals(listOf<VoiceText.Key?>(VoiceText.Key.NOTHING_HEARD), ends)
        assertEquals(MicPhase.OFF, phases.last())
    }

    @Test fun aLongSilenceAfterHisWordsEndsWithoutAComplaint() {
        session.start()
        words("تم", true)
        repeat(20) { if (session.active) tell(Heard.Failed(NO_MATCH), after = 5_000) }
        assertEquals(listOf<VoiceText.Key?>(null), ends)
    }

    @Test fun noDictationPassesTheTimeLimit() {
        session.start()
        while (time < DictationSession.LONGEST_MS - 2_000) words("كلام", true)
        assertTrue(session.active)
        pass(4_000)
        assertFalse(session.active)
    }

    @Test fun hisTapClosesTheMicrophoneAndKeepsTheLastWords() {
        session.start()
        tell(Heard.Ready)
        words("آخر", false)
        session.stop()
        assertTrue(engines.last().finished)
        assertEquals(MicPhase.WRITING, phases.last())
        engines.last().tell(Heard.Words("آخر كلمة", true))
        assertEquals("آخر كلمة.", words.last())
        assertEquals(listOf<VoiceText.Key?>(null), ends)
    }

    @Test fun theEndDoesNotWaitForARecognizerThatStaysSilent() {
        session.start()
        tell(Heard.Ready)
        session.stop()
        assertTrue(session.active)
        pass(DictationSession.LAST_WORDS_MS)
        assertFalse(session.active)
        assertTrue(engines.last().closed)
    }

    @Test fun afterACancelNothingMoreIsWritten() {
        session.start()
        words("كلمة", false)
        val late = engines.last().tell
        session.cancel()
        late(Heard.Words("كلمة متأخرة", true))
        assertEquals(listOf("كلمة"), words)
        assertTrue(engines.last().closed)
        pass(60_000)
        assertEquals("no round opens after a cancel", 1, rounds())
        assertEquals(1, ends.size)
    }

    @Test fun aTapBeforeTheMicrophoneOpensCancelsAtOnce() {
        session.start()
        session.stop()
        assertFalse(session.active)
        assertEquals(listOf(MicPhase.OPENING, MicPhase.OFF), phases)
    }

    @Test fun aLostConnectionTriesTheOtherWaysThenSaysItAndKeepsTheWords() {
        session.start()
        words("نصف جملة", false)
        repeat(8) { if (session.active) tell(Heard.Failed(NETWORK)) }
        assertEquals(listOf<VoiceText.Key?>(VoiceText.Key.NETWORK), ends)
        assertEquals(listOf("نصف جملة"), words)
        assertEquals(DictationPlan.attempts("ar-LB", false), engines.map { it.asked.first() }.take(3))
    }

    @Test fun aHalfSentenceIsNotLostWhenTheRecognizerIsReplaced() {
        session.start()
        words("نصف جملة", false)
        tell(Heard.Failed(NETWORK))
        words("ثم بقيتها", true)
        words("وأخرى", false)
        tell(Heard.Failed(NO_MATCH), after = 5_000)
        words("نهاية", true)
        assertEquals("نصف جملة ثم بقيتها وأخرى نهاية", box)
    }

    @Test fun aConnectionThatComesBackGoesOn() {
        session.start()
        words("قبل", true)
        tell(Heard.Failed(NETWORK))
        words("بعد", true)
        assertTrue(session.active)
        assertEquals(listOf("قبل.", "بعد."), words)
    }

    @Test fun anUnknownLanguageTriesTheNextWayAndSaysSoAtTheEnd() {
        session.start()
        repeat(3) { tell(Heard.Failed(LANGUAGE)) }
        assertEquals(listOf<VoiceText.Key?>(VoiceText.Key.NO_LANGUAGE), ends)
        assertEquals(3, engines.size)
    }

    @Test fun aRecognizerThatClosesAtOnceIsNotTakenForSilence() {
        session.start()
        repeat(DictationSession.TRIES + 1) { tell(Heard.Failed(NO_MATCH), after = 410) }
        assertEquals(listOf<VoiceText.Key?>(VoiceText.Key.TRY_AGAIN), ends)
    }

    @Test fun aRecognizerThatNeverAnswersIsReplacedThenReported() {
        session.start()
        pass(DictationSession.NO_ANSWER_MS + DictationSession.RETRY_MS)
        assertEquals(2, engines.size)
        pass(60_000)
        assertEquals(listOf<VoiceText.Key?>(VoiceText.Key.TRY_AGAIN), ends)
        assertTrue(engines.all { it.closed })
    }

    @Test fun aRefusedMicrophoneStopsAtOnce() {
        session.start()
        tell(Heard.Failed(PERMISSION))
        assertEquals(listOf<VoiceText.Key?>(VoiceText.Key.NO_PERMISSION), ends)
        assertEquals(1, rounds())
    }

    @Test fun unclearWordsAreWrittenButHeIsAskedToCheckThem() {
        session.start()
        words("ربما", true, sure = 0.2f)
        session.stop()
        pass(DictationSession.LAST_WORDS_MS)
        assertEquals(listOf<VoiceText.Key?>(VoiceText.Key.UNCLEAR), ends)
        assertEquals(listOf("ربما."), words)
    }

    @Test fun theStatesFollowWhatHappens() {
        session.start()
        tell(Heard.Ready)
        tell(Heard.Speaking)
        words("نعم", true)
        session.stop()
        pass(DictationSession.LAST_WORDS_MS)
        assertEquals(listOf(MicPhase.OPENING, MicPhase.LISTENING, MicPhase.HEARING, MicPhase.LISTENING,
            MicPhase.WRITING, MicPhase.OFF), phases)
    }

    @Test fun aRecognizerThatOnlySendsLoudnessCannotKeepTheMicrophoneOpen() {
        session.start()
        tell(Heard.Ready)
        repeat(59) { tell(Heard.Level(-1f + it % 2)) }
        assertFalse(session.active)
        assertTrue(engines.all { it.closed })
        assertEquals(listOf<VoiceText.Key?>(VoiceText.Key.NOTHING_HEARD), ends)
        pass(DictationSession.LONGEST_MS)
        assertEquals("nothing opens again", 1, rounds())
    }

    @Test fun silenceIsCountedFromTheLastWordsAlsoWhenNothingFollowsThem() {
        session.start()
        tell(Heard.Ready)
        words("كلام", false, null)
        pass(DictationSession.SILENCE_MS - DictationSession.LAST_WORDS_MS - 1)
        assertFalse(engines.last().finished)
        assertTrue(session.active)
        pass(DictationSession.LAST_WORDS_MS + 1)
        assertFalse(session.active)
        assertTrue(engines.last().closed)
        assertEquals(listOf<VoiceText.Key?>(null), ends)
    }

    private fun broken(open: (Attempt) -> Recognizer) =
        DictationSession(DictationPlan.attempts("ar-LB", false), open,
            VoiceClock({ time }) { wait, work -> waiting += time + wait to work }, out)

    @Test fun aServiceThatCannotBeCreatedEndsOnceAndLeavesTyping() {
        var asked = 0
        val dead = broken { asked++; error("no service") }
        dead.start()
        assertFalse(dead.active)
        assertEquals(MicPhase.OFF, phases.last())
        assertEquals(listOf<VoiceText.Key?>(VoiceText.Key.NO_DICTATION), ends)
        assertEquals("each way once", DictationPlan.attempts("ar-LB", false).size, asked)
        pass(DictationSession.LONGEST_MS)
        assertEquals(1, ends.size)
        assertEquals(DictationPlan.attempts("ar-LB", false).size, asked)
    }

    @Test fun aServiceThatThrowsWhileOpeningOrClosingIsLetGo() {
        var closed = 0
        val dead = broken {
            object : Recognizer {
                override fun listen(attempt: Attempt, tell: (Heard) -> Unit) = error("listen")
                override fun finish() = error("finish")
                override fun close() { closed++; error("close") }
            }
        }
        dead.start()
        assertFalse(dead.active)
        assertEquals(DictationPlan.attempts("ar-LB", false).size, closed)
        assertEquals(listOf<VoiceText.Key?>(VoiceText.Key.NO_DICTATION), ends)
    }

    @Test fun whenOnlyOneWayCannotOpenTheNextOneListens() {
        var asked = 0
        val half = broken { if (asked++ == 0) error("not on this phone") else Fake().also(engines::add) }
        half.start()
        engines.last().tell(Heard.Ready)
        assertEquals(MicPhase.LISTENING, phases.last())
        assertTrue(ends.isEmpty())
    }

    private companion object {
        const val NETWORK = 2
        const val SPEECH_TIMEOUT = 6
        const val NO_MATCH = 7
        const val PERMISSION = 9
        const val LANGUAGE = 12
    }
}
