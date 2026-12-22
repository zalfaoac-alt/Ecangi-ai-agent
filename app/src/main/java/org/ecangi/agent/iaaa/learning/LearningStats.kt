package org.ecangi.agent.iaaa.learning

import java.time.LocalDate
import kotlin.math.sqrt

/** Success share of two consecutive periods, or null shares when a period has too few runs to say anything. */
data class Progress(val before: Double?, val now: Double?, val runsBefore: Int, val runsNow: Int)

object LearningStats {
    const val PROGRESS_DAYS = 14L
    private const val MIN_PROGRESS_RUNS = 10
    /** 95% two-sided. */
    private const val Z = 1.96

    /** Wilson score interval of [hits] out of [total]. */
    fun interval(hits: Int, total: Int): ClosedFloatingPointRange<Double> {
        if (total <= 0) return 0.0..1.0
        val n = total.toDouble()
        val p = hits / n
        val z2 = Z * Z
        val centre = p + z2 / (2 * n)
        val spread = Z * sqrt(p * (1 - p) / n + z2 / (2 * n) / (2 * n))
        val scale = 1 + z2 / n
        return ((centre - spread) / scale).coerceIn(0.0, 1.0)..((centre + spread) / scale).coerceIn(0.0, 1.0)
    }

    /** Is Eagle getting better? Share of tool runs that worked, last two weeks against the two before. */
    fun progress(state: ExperienceState, today: LocalDate): Progress {
        val split = today.minusDays(PROGRESS_DAYS - 1)
        fun sum(from: LocalDate, to: LocalDate) = state.days.filterKeys { it in from..to }.values
            .flatMap { it.tools.values }.fold(Tally(), Tally::plus)
        fun share(t: Tally) = if (t.runs >= MIN_PROGRESS_RUNS) t.worked.toDouble() / t.runs else null
        val before = sum(split.minusDays(PROGRESS_DAYS), split.minusDays(1))
        val now = sum(split, today)
        return Progress(share(before), share(now), before.runs, now.runs)
    }
}
