package org.ecangi.agent.iaaa.learning

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class LearningStatsTest {
    private val today = LocalDate.of(2026, 12, 22)
    private fun days(tool: String, vararg t: Pair<Int, Tally>) =
        t.associate { (n, tally) -> today.minusDays(n.toLong()) to LearningDay(tools = mapOf(tool to tally)) }

    @Test fun theIntervalIsBoundedAndNarrowsWithEvidence() {
        assertEquals(0.0..1.0, LearningStats.interval(0, 0))
        for (n in 1..40) for (k in 0..n) {
            val i = LearningStats.interval(k, n)
            assertTrue("$k/$n $i", i.start in 0.0..1.0 && i.endInclusive in 0.0..1.0 && k.toDouble() / n in
                (i.start - 1e-9)..(i.endInclusive + 1e-9))
        }
        // Wilson 95% for 8 of 10, a published reference value: 0.490 to 0.943.
        assertEquals(0.490, LearningStats.interval(8, 10, 1.96).start, 0.001)
        assertEquals(0.943, LearningStats.interval(8, 10, 1.96).endInclusive, 0.001)
        assertTrue(LearningStats.interval(8, 10).start < LearningStats.interval(8, 10, 1.96).start)
    }

    private fun trend(vararg d: Map<LocalDate, LearningDay>): Progress {
        val days = d.flatMap { it.entries }.groupBy({ it.key }, { it.value.tools })
            .mapValues { (_, all) -> LearningDay(tools = all.fold(emptyMap()) { sum, t -> sum + t }) }
        return LearningStats.progress(ExperienceState(days), today)
    }

    @Test fun theWeightedDifferenceIsTheMantelHaenszelValue() {
        // a: 0.9 - 0.5 with 20 against 60 runs (weight 15); b: 0.2 - 0.5 with 60 against 20 (weight 15).
        val p = trend(days("a", 14 to Tally(30, 30)), days("b", 14 to Tally(10, 10)),
            days("a", 0 to Tally(18, 2)), days("b", 0 to Tally(12, 48)))
        assertEquals((0.4 * 15 - 0.3 * 15) / 30, requireNotNull(p.change), 1e-9)
    }

    @Test fun aPerfectFortnightIsNotTreatedAsCertain() {
        assertEquals(Trend.NO_CLEAR_CHANGE, trend(days("x", 0 to Tally(20), 14 to Tally(21, 4))).trend)
    }

    @Test fun progressComparesTwoFortnightsAndAdmitsWhenItCannot() {
        val p = trend(days("x", 0 to Tally(19, 1), 13 to Tally(19, 1), 14 to Tally(10, 10), 27 to Tally(10, 10),
            28 to Tally(0, 99)))
        assertEquals(Trend.BETTER, p.trend)
        assertEquals(0.45, requireNotNull(p.change), 1e-9)
        assertEquals(40 to 40, p.runsBefore to p.runsNow)
        assertEquals(Trend.WORSE, trend(days("x", 0 to Tally(10, 30), 14 to Tally(30, 10))).trend)
        assertEquals(Trend.NO_CLEAR_CHANGE, trend(days("x", 0 to Tally(18, 2), 14 to Tally(17, 3))).trend)
        assertEquals(Trend.NO_CLEAR_CHANGE, trend(days("x", 0 to Tally(20), 14 to Tally(20))).trend)
        assertEquals(Trend.NOT_ENOUGH, trend(days("x", 0 to Tally(99), 14 to Tally(19))).trend)
        assertNull(trend(days("x", 0 to Tally(99)), days("y", 14 to Tally(99))).change)
    }

    /** Simpson's paradox: each tool got worse, yet the plain total rises from 55% to 73% because the mix changed. */
    @Test fun usingAnEasyToolMoreOftenIsNotProgress() {
        val before = arrayOf(days("web", 14 to Tally(80, 20)), days("page", 14 to Tally(30, 70)))
        val now = arrayOf(days("web", 0 to Tally(140, 40)), days("page", 0 to Tally(5, 15)))
        val p = trend(*before, *now)
        assertTrue("change ${p.change}", requireNotNull(p.change) < 0)
        assertEquals(Trend.NO_CLEAR_CHANGE, p.trend)
    }
}
