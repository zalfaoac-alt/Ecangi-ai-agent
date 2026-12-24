package org.ecangi.agent.iaaa.learning

import java.time.LocalDate
import kotlin.math.sqrt

enum class Trend { NOT_ENOUGH, NO_CLEAR_CHANGE, BETTER, WORSE }

/** [change] is the difference in success share between the two fortnights, for the same tools; null when unknown. */
data class Progress(val trend: Trend, val change: Double? = null, val runsBefore: Int = 0, val runsNow: Int = 0)

object LearningStats {
    const val PROGRESS_DAYS = 14L
    private const val MIN_PROGRESS_RUNS = 20
    /** 99% two-sided, for suggestions that are looked at every day. */
    private const val Z_SUGGEST = 2.576
    /** 95% two-sided, for the trend line, which changes nothing. */
    private const val Z_TREND = 1.96

    /** Wilson score interval of [hits] out of [total]. */
    fun interval(hits: Int, total: Int, z: Double = Z_SUGGEST): ClosedFloatingPointRange<Double> {
        if (total <= 0) return 0.0..1.0
        val n = total.toDouble()
        val p = hits / n
        val z2 = z * z
        val centre = p + z2 / (2 * n)
        val spread = z * sqrt(p * (1 - p) / n + z2 / (2 * n) / (2 * n))
        val scale = 1 + z2 / n
        return ((centre - spread) / scale).coerceIn(0.0, 1.0)..((centre + spread) / scale).coerceIn(0.0, 1.0)
    }

    /**
     * Is Eagle getting better? Last two weeks against the two before, tool by tool (Mantel-Haenszel difference). A
     * plain total would call it progress when he merely used an easy tool more often, even if every tool got worse.
     */
    fun progress(state: ExperienceState, today: LocalDate): Progress {
        val split = today.minusDays(PROGRESS_DAYS - 1)
        val before = tools(state, split.minusDays(PROGRESS_DAYS), split.minusDays(1))
        val now = tools(state, split, today)
        val pairs = before.keys.intersect(now.keys).map { before.getValue(it) to now.getValue(it) }
        val runsBefore = pairs.sumOf { it.first.runs }
        val runsNow = pairs.sumOf { it.second.runs }
        if (minOf(runsBefore, runsNow) < MIN_PROGRESS_RUNS) return Progress(Trend.NOT_ENOUGH, null, runsBefore, runsNow)
        val (change, error) = difference(pairs)
        val trend = when {
            change - Z_TREND * error > 0 -> Trend.BETTER
            change + Z_TREND * error < 0 -> Trend.WORSE
            else -> Trend.NO_CLEAR_CHANGE
        }
        return Progress(trend, change, runsBefore, runsNow)
    }

    private fun tools(state: ExperienceState, from: LocalDate, to: LocalDate): Map<String, Tally> {
        val days = state.days.filterKeys { it in from..to }.values
        return days.flatMap { it.tools.entries }.groupBy({ it.key }, { it.value })
            .mapValues { (_, t) -> t.fold(Tally(), Tally::plus) }.filterValues { it.runs > 0 }
    }

    /** The weighted difference (now minus before) and its standard error; the error is smoothed so 0 of n is not 0. */
    private fun difference(pairs: List<Pair<Tally, Tally>>): Pair<Double, Double> {
        var weights = 0.0
        var sum = 0.0
        var variance = 0.0
        for ((b, n) in pairs) {
            val w = b.runs.toDouble() * n.runs / (b.runs + n.runs)
            weights += w
            sum += w * (n.worked.toDouble() / n.runs - b.worked.toDouble() / b.runs)
            variance += w * w * (spread(b) + spread(n))
        }
        return sum / weights to sqrt(variance) / weights
    }

    private fun spread(t: Tally): Double {
        val p = (t.worked + 1.0) / (t.runs + 2.0)
        return p * (1 - p) / (t.runs + 2.0)
    }
}
