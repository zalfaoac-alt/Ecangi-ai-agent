package org.ecangi.agent.iaaa.metacog

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln

/**
 * How much agreement between several answers is worth.
 *
 * Base: the Beta stopping rule of Adaptive-Consistency (Aggarwal et al., EMNLP 2023, arXiv 2305.11860; reference code
 * MIT, package AdaptiveConsistency 1.0.0). With a votes for the first answer and b for the second, the confidence is
 * P(p > 1/2) under Beta(a + 1, b + 1).
 *
 * Added for Eagle: answers of one model share their mistakes, so ten equal answers are not ten witnesses (arXiv
 * 2603.06612). Votes of one family are reduced by the design effect n / (1 + (n - 1) r) (Kish), where r is the share of
 * error they have in common. With r = 0 the rule is exactly the published one.
 */
object Agreement {
    /** Until it is measured on Eagle's own verified answers this is a cautious setting, not a finding. */
    const val DEFAULT_SHARED_ERROR = 0.3

    fun effectiveVotes(perFamily: Collection<Int>, sharedError: Double = DEFAULT_SHARED_ERROR): Double {
        require(sharedError in 0.0..1.0)
        return perFamily.filter { it > 0 }.sumOf { n -> n / (1 + (n - 1) * sharedError) }
    }

    fun confidence(first: Double, second: Double): Double {
        require(first >= second && second >= 0)
        return if (first == second) HALF else 1 - lowerHalf(first + 1, second + 1)
    }

    /** Regularised incomplete beta at x = 1/2. The mean is at or above 1/2 here, so the series converges directly. */
    private fun lowerHalf(a: Double, b: Double): Double {
        val front = exp(logGamma(a + b) - logGamma(a) - logGamma(b) + (a + b) * ln(HALF)) / a
        return front * continuedFraction(a, b)
    }

    /** Lentz's method for the continued fraction of the incomplete beta function (Numerical Recipes, 6.4). */
    private fun continuedFraction(a: Double, b: Double): Double {
        var c = 1.0
        var d = 1 / nonZero(1 - (a + b) * HALF / (a + 1))
        var result = d
        var m = 1
        var step = 0.0
        while (m <= MAX_TERMS && abs(step - 1) > PRECISION) {
            val even = m * (b - m) * HALF / ((a + 2 * m - 1) * (a + 2 * m))
            d = 1 / nonZero(1 + even * d)
            c = nonZero(1 + even / c)
            result *= d * c
            val odd = -(a + m) * (a + b + m) * HALF / ((a + 2 * m) * (a + 2 * m + 1))
            d = 1 / nonZero(1 + odd * d)
            c = nonZero(1 + odd / c)
            step = d * c
            result *= step
            m++
        }
        return result
    }

    private fun nonZero(v: Double) = if (abs(v) < TINY) TINY else v

    /** Stirling's series after shifting the argument up; relative error below 1e-13 for arguments of one or more. */
    private fun logGamma(x: Double): Double {
        var shift = 0.0
        var y = x
        while (y < STIRLING_FROM) { shift += ln(y); y += 1 }
        val inverse = 1 / (y * y)
        val series = (S1 - inverse * (S2 - inverse * (S3 - inverse * S4))) / y
        return (y - HALF) * ln(y) - y + HALF_LOG_TWO_PI + series - shift
    }

    private const val HALF = 0.5
    private const val MAX_TERMS = 300
    private const val PRECISION = 1e-14
    private const val TINY = 1e-300
    private const val STIRLING_FROM = 12.0
    private const val HALF_LOG_TWO_PI = 0.9189385332046727
    private const val S1 = 1.0 / 12
    private const val S2 = 1.0 / 360
    private const val S3 = 1.0 / 1260
    private const val S4 = 1.0 / 1680
}
