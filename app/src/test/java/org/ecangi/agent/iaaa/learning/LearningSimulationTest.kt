package org.ecangi.agent.iaaa.learning

import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.util.Random

/**
 * The thresholds against a known truth: a simulated owner and simulated tools, the question asked again every day for a
 * year. A single interval says nothing about 365 looks at it, so the false alarms are measured here, not assumed.
 */
class LearningSimulationTest {
    private val start = LocalDate.of(2026, 1, 1)
    private val random = Random(20261222L)

    /** Uses in one day: a binomial approximation of about [rate] a day. */
    private fun uses(rate: Double): Int = (1..TRIES).count { random.nextDouble() < rate / TRIES }

    /** Share of simulated periods of [days] days in which [id] was ever suggested. */
    private fun suggested(id: String, days: Int, rate: Double, day: (Int, Int) -> Tally): Double {
        val hits = (1..OWNERS).count {
            val state = HashMap<LocalDate, LearningDay>()
            (0 until days).any { d ->
                val today = start.plusDays(d.toLong())
                state[today] = LearningDay(tools = mapOf("x" to day(d, uses(rate))))
                state.remove(today.minusDays(LearningAnalyst.WINDOW_DAYS))
                LearningAnalyst.suggestions(ExperienceState(state), today, emptySet()).any { it.id == id }
            }
        }
        return hits.toDouble() / OWNERS
    }

    private fun split(n: Int, chance: Double, hit: (Int, Int) -> Tally): Tally {
        val k = (1..n).count { random.nextDouble() < chance }
        return hit(k, n - k)
    }
    private fun failing(share: Double) = { _: Int, n: Int -> split(n, share) { bad, good -> Tally(good, bad) } }
    private fun refusing(share: Double) = { _: Int, n: Int -> split(n, share) { no, yes -> Tally(yes, 0, no) } }

    @Test fun aGoodToolIsAlmostNeverCalledWeakInAWholeYear() {
        for (rate in RATES) {
            val alarms = suggested("weak:x", YEAR, rate, failing(0.2))
            assertTrue("rate $rate: $alarms", alarms <= 0.02)
        }
    }

    @Test fun anOwnerWhoSometimesSaysNoIsAlmostNeverMisread() {
        for (rate in RATES) {
            val alarms = suggested("declined:x", YEAR, rate, refusing(0.2))
            assertTrue("rate $rate: $alarms", alarms <= 0.04)
        }
    }

    @Test fun realPatternsAreFoundWithinTwoMonths() {
        for (rate in RATES) {
            val refused = suggested("declined:x", TWO_MONTHS, rate, refusing(0.95))
            assertTrue("refusals, rate $rate: $refused", refused >= 0.95)
        }
        val weak = suggested("weak:x", TWO_MONTHS, 1.0, failing(0.8))
        assertTrue("weak: $weak", weak >= 0.95)
    }

    @Test fun aThreeDayOutageOfAGoodToolIsNotAVerdictOnTheTool() {
        for (rate in RATES) {
            val alarms = suggested("weak:x", TWO_MONTHS, rate) { d, n ->
                failing(if (d in 20..22) 1.0 else 0.03)(d, n)
            }
            assertTrue("rate $rate: $alarms", alarms <= 0.03)
        }
    }

    private companion object {
        const val OWNERS = 300
        const val YEAR = 365
        const val TWO_MONTHS = 60
        const val TRIES = 12
        val RATES = listOf(0.3, 1.0, 3.0)
    }
}
