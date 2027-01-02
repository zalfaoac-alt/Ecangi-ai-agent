package org.ecangi.agent.iaaa.progress

import org.ecangi.agent.iaaa.progress.WorkLog.Event
import org.ecangi.agent.iaaa.progress.WorkLog.Kind
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ProgressWordsTest {
    private val before = java.util.Locale.getDefault()
    @Before fun arabic() = java.util.Locale.setDefault(java.util.Locale.forLanguageTag("ar"))
    @After fun back() = java.util.Locale.setDefault(before)
    private val minute = ProgressWords.MINUTE
    private val every = 7 * minute
    private fun at(m: Int) = 1_000L + m * minute
    private val plan = listOf(Event(at(0), Kind.STARTED, "start", "x")) + (1..5)
        .map { Event(at(0), Kind.PLANNED, "g$it", "goal $it") }
    private fun state(vararg more: Event, said: Int? = null) =
        WorkLog.State(plan + more, said = said?.let { WorkLog.Said(at(it), "before") })

    @Test fun thePlanComesFirstThenAWordAtHisOwnPace() {
        assertFalse(ProgressWords.due(WorkLog.State(plan.take(1)), at(1), every))
        assertTrue(ProgressWords.due(state(), at(0), every))
        assertFalse(ProgressWords.due(state(said = 0), at(6), every))
        assertTrue(ProgressWords.due(state(said = 0), at(7), every))
        assertTrue("work without a plan is not silent either",
            ProgressWords.due(WorkLog.State(plan.take(1)), at(7), every))
        assertFalse(ProgressWords.due(state(said = 0).copy(closed = true), at(9), every))
    }

    @Test fun anObstacleOrAnImportantFindIsToldAtOnceButNotTwiceInAMinute() {
        val found = Event(at(2), Kind.FOUND, "g1", "a line closed", major = true)
        assertTrue(ProgressWords.due(state(found, said = 0), at(2), every))
        assertFalse(ProgressWords.due(state(found.copy(major = false), said = 0), at(2), every))
        assertFalse(ProgressWords.due(state(found.copy(at = at(2) + 10), said = 2), at(2) + 20, every))
        assertTrue(ProgressWords.due(state(Event(at(2), Kind.BLOCKED, "b", "b"), said = 0), at(2), every))
    }

    @Test fun theMessageCountsWhatIsFinishedAndReckonsTheRestFromIt() {
        val text = ProgressWords.message("أسعار الشحن", state(Event(at(3), Kind.FOUND, "g1", "شركتان أوقفتا الخط"),
            Event(at(3), Kind.CLOSED, "g1", ""), Event(at(6), Kind.CLOSED, "g2", ""),
            Event(at(6), Kind.READING, "a.example", "a.example"), said = 0), at(6))
        assertEquals("أسعار الشحن، بعد 6 دقائق.\nبحثتُ في 2 من 5 نقاط، ووجدتُ ما يفيد في 1 منها.\n" +
            "الأهم حتى الآن (لم يُراجع بعد): شركتان أوقفتا الخط\nأقرأ الآن: a.example\n" +
            "الباقي من الخطة الحالية تقريباً 9 دقائق.", text)
    }

    @Test fun itSaysHonestlyWhenThereIsNothingNewOrNothingAtAll() {
        assertTrue("لم أجد بعد" in ProgressWords.message("x", state(said = 0), at(7)))
        val old = state(Event(at(3), Kind.FOUND, "g1", "شركتان"), said = 5)
        assertTrue("لا جديد منذ آخر رسالة" in ProgressWords.message("x", old, at(12)))
        assertFalse("no time is invented", "تقريباً" in ProgressWords.message("x", old, at(12)))
    }

    @Test fun theFirstMessageIsThePlan() {
        val text = ProgressWords.message("x", state(), at(0))
        assertTrue("وهذه خطتي" in text && "• goal 1" in text && "• goal 5" in text)
    }

    @Test fun minutesAreWrittenAsTheyAreSaid() {
        assertEquals(listOf("أقل من دقيقة", "دقيقة واحدة", "دقيقتين", "10 دقائق", "11 دقيقة"),
            listOf(0, 1, 2, 10, 11).map { ProgressWords.minutes(it * minute) })
    }

    @Test fun aPartThatGaveNothingIsNotCountedAsAFind() {
        val closed = (1..3).map { Event(at(3), Kind.CLOSED, "g$it", "") }.toTypedArray()
        assertTrue("في 3 من 5 نقاط، ووجدتُ ما يفيد في 0 منها" in ProgressWords.message(
            "x", state(*closed, said = 0), at(7)))
        val one = state(*closed, Event(at(3), Kind.FOUND, "g2", "شركتان"), said = 0)
        assertTrue("ما يفيد في 1 منها" in ProgressWords.line(one))
    }

    /** Dot M03, M07. */
    @Test fun theLatestImportantFindIsNamedAndHalfAMinuteIsRoundedUp() {
        val two = state(Event(at(1), Kind.FOUND, "g1", "older", major = true),
            Event(at(2), Kind.FOUND, "g2", "newer", major = true),
            Event(at(3), Kind.FOUND, "g3", "small"), said = 0)
        val text = ProgressWords.message("x", two, at(4))
        assertTrue(text, "newer" in text && "older" !in text && "small" !in text)
        assertEquals(ProgressWords.minutes(2 * minute), ProgressWords.minutes(minute + minute / 2))
        assertEquals(ProgressWords.minutes(minute), ProgressWords.minutes(minute + minute / 2 - 1))
    }

    /** Dot M7-27, M7-28. */
    @Test fun theLastingNoticeIsOneLineAndALongWordIsCutWithOneSign() {
        val reading = state(Event(at(1), Kind.READING, "a.example", "a.example"), said = 0)
        val whole = ProgressWords.line(reading)
        val doing = ProgressWords.line(WorkLog.State(listOf(Event(at(1), Kind.READING, "a.example", "a.example"))))
        assertTrue(whole, whole.endsWith(" $doing") && !whole.contains("/"))
        val long = ProgressWords.line(WorkLog.State(listOf(Event(at(1), Kind.READING, "x", "word ".repeat(80)))))
        assertTrue(long, "word…" in long && "..." !in long)
    }
}
