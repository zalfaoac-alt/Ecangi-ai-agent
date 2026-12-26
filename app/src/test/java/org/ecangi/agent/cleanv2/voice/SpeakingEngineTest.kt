package org.ecangi.agent.cleanv2.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeakingEngineTest {
    private val events = object : SpeechEvents {
        override fun started(utterance: String) = Unit
        override fun range(utterance: String, start: Int, end: Int) = Unit
        override fun ended(utterance: String, spoken: Boolean) = Unit
    }

    @Test fun anEngineThatIsNotOpenRefusesTextInsteadOfLosingItSilently() {
        val engine = SpeakingEngine(events)
        assertFalse(engine.say("text", "id#0#0", flush = true))
        val failed = mutableListOf<Boolean>()
        Reading("id", "m", listOf("text"), engine, {}) { failed += true }.start()
        assertTrue(failed.single())
    }

    @Test fun stoppingOrClosingBeforeTheFirstUseIsHarmless() {
        SpeakingEngine(events).run { silence(); rate(1f); close(); silence() }
    }

    private var time = 0L
    private val waiting = mutableListOf<Pair<Long, () -> Unit>>()
    private val answers = mutableListOf<(Boolean) -> Unit>()
    private val shut = mutableListOf<String>()
    private val one = OneEngine<String>({ wait, work -> waiting += time + wait to work }, {}, { shut += it })
    private val used = mutableListOf<String>()
    private fun wish(name: String) = one.with({ tell -> answers += tell; "e${answers.size}" }) { used += "$name:$it" }
    private fun pass(ms: Long) {
        val until = time + ms
        while (true) {
            val next = waiting.filter { it.first <= until }.minByOrNull { it.first } ?: break
            waiting.remove(next)
            time = next.first
            next.second()
        }
        time = until
    }

    @Test fun theTimeLimitOfAnEngineLetGoNeverEndsTheNextOne() {
        wish("first"); answers[0](true); pass(5_000)
        one.close()
        wish("second"); pass(OneEngine.NO_ANSWER_MS - 5_000)  // the first one's limit is reached now
        assertEquals(listOf("first:e1"), used)
        answers[1](true); pass(0)
        assertEquals(listOf("first:e1", "second:e2"), used)
        assertEquals(listOf("e1"), shut)
    }

    @Test fun aLateAnswerOfAnEngineLetGoIsNotTakenForTheNextOne() {
        wish("first"); one.close(); wish("second")
        answers[0](false); pass(0)
        answers[0](true); pass(0)
        assertEquals(emptyList<String>(), used)
        answers[1](true); pass(0)
        assertEquals(listOf("second:e2"), used)
    }

    @Test fun aCancelledWishIsReplacedByTheNextOneWhileTheEngineOpens() {
        wish("cancelled"); one.forgetWish(); wish("wanted")
        answers.single()(true); pass(0)
        assertEquals(listOf("wanted:e1"), used)
    }

    @Test fun anEngineThatNeverAnswersIsReportedOnceAndTriedAgainAtTheNextTap() {
        wish("a"); pass(OneEngine.NO_ANSWER_MS)
        assertEquals(listOf("a:null"), used)
        answers[0](true); pass(0)
        assertEquals(1, used.size)
        wish("b"); answers[1](true); pass(OneEngine.NO_ANSWER_MS)
        assertEquals(listOf("a:null", "b:e2"), used)
    }
}
