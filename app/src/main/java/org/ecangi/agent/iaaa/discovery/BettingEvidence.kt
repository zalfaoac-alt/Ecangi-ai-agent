package org.ecangi.agent.iaaa.discovery

/**
 * Evidence against "the mean is at most [limit]" for values between 0 and 1, one value at a time.
 *
 * Testing by betting (Waudby-Smith and Ramdas, "Estimating means of bounded random variables by betting", JRSS B 2024,
 * arXiv 2010.09686): start with 1 and bet on the next value before seeing it. If the claim is true the capital cannot
 * be expected to grow, whenever one looks and whenever one stops, so capital 20 is evidence at the 5 % level. Looking
 * often or stopping at a good moment therefore cannot create a false discovery. The bet is the approximate Kelly bet
 * of the authors' package confseq 0.0.11 (MIT), one-sided and at most half of the largest safe bet.
 */
class BettingEvidence(private val limit: Double) {
    var capital = 1.0
        private set
    var count = 0
        private set
    private var sum = PRIOR_MEAN
    private var squares = PRIOR_VARIANCE

    init { require(limit > 0 && limit < 1) }

    fun add(value: Double) {
        require(value in 0.0..1.0) { "Outside 0..1: $value" }
        val lead = sum / (count + 1) - limit
        val variance = squares / (count + 1)
        val bet = (lead / (variance + lead * lead)).coerceIn(0.0, SHARE / limit)
        capital *= 1 + bet * (value - limit)
        count++
        sum += value
        val off = value - sum / (count + 1)
        squares += off * off
    }

    private companion object {
        const val PRIOR_MEAN = 0.5
        const val PRIOR_VARIANCE = 0.25
        const val SHARE = 0.5
    }
}

/** Decisions over many hypotheses at once, so that trying many ideas does not produce findings by luck. */
object FalseDiscovery {
    /**
     * The e-BH rule (Wang and Ramdas, "False discovery rate control with e-values", JRSS B 2022): among the selected,
     * the expected share of false ones is at most [level], however the hypotheses depend on each other.
     */
    fun select(capital: Map<String, Double>, level: Double): Set<String> {
        require(level > 0 && level < 1 && capital.values.all { it >= 0 })
        val ranked = capital.entries.sortedByDescending { it.value }
        val last = ranked.withIndex().lastOrNull { (i, e) -> e.value >= ranked.size / (level * (i + 1)) }?.index ?: -1
        return ranked.take(last + 1).map { it.key }.toSet()
    }
}
