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
        assertEquals(0.490, LearningStats.interval(8, 10).start, 0.001)
        assertEquals(0.943, LearningStats.interval(8, 10).endInclusive, 0.001)
    }

    @Test fun progressComparesTwoFortnightsAndAdmitsWhenItCannot() {
        val d = days("x", 0 to Tally(9, 1), 13 to Tally(9, 1), 14 to Tally(5, 5), 27 to Tally(5, 5), 28 to Tally(0, 99))
        val p = LearningStats.progress(ExperienceState(d), today)
        assertEquals(Progress(0.5, 0.9, 20, 20), p)
        val few = LearningStats.progress(ExperienceState(days("x", 0 to Tally(9))), today)
        assertNull(few.now)
        assertNull(few.before)
    }
}
