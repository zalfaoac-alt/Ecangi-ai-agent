package org.ecangi.agent.iaaa.selfcheck

import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.ln1p
import kotlin.math.pow
import org.ecangi.agent.iaaa.selfcheck.AuditDecision.Verdict

/** Reliability calculations for a single declared scenario; no verdict is inferred from missing evidence. */
internal object AuditStatistics {
    private const val TAIL = 0.05
    data class Summary(val passed: Int, val applicable: Int, val insufficient: Int, val notApplicable: Int,
                       val passRate: Double?, val passK: Double?, val lower95: Double?)

    fun summarize(trials: List<Verdict>, k: Int): Summary {
        require(k > 0)
        val passed = trials.count { it == Verdict.PASS }
        val missing = trials.count { it == Verdict.INSUFFICIENT_EVIDENCE }
        val excluded = trials.count { it == Verdict.NOT_APPLICABLE }
        val n = trials.size - excluded
        val rate = if (n == 0) null else passed.toDouble() / n
        val passK = if (missing > 0 || k > n) null else allSuccessfulSubsets(passed, n, k)
        val confidence = if (missing == 0 && n > 0) lowerBound(passed, n) else null
        return Summary(passed, n, missing, excluded, rate, passK, confidence)
    }

    // Tau-bench estimate: C(passed,k) / C(n,k), evaluated without factorial overflow.
    private fun allSuccessfulSubsets(passed: Int, n: Int, k: Int): Double {
        if (passed < k) return 0.0
        var p = 1.0
        for (i in 0 until k) p *= (passed - i).toDouble() / (n - i)
        return p
    }

    // Invert the exact binomial upper tail P(X >= observed), not a normal approximation.
    private fun lowerBound(passed: Int, n: Int): Double {
        if (passed == 0) return 0.0
        if (passed == n) return TAIL.pow(1.0 / n)
        var lo = 0.0
        var hi = 1.0
        val logThreshold = ln(TAIL)
        val logChoose = (1..minOf(passed, n - passed)).sumOf { i ->
            ln((n - i + 1).toDouble()) - ln(i.toDouble())
        }
        repeat(60) {
            val p = (lo + hi) / 2
            if (p == lo || p == hi) return lo
            if (logUpperTail(passed, n, p, logChoose) < logThreshold) lo = p else hi = p
        }
        return lo
    }

    private fun logUpperTail(passed: Int, n: Int, p: Double, logChoose: Double): Double {
        val lp = ln(p)
        val lq = ln1p(-p)
        var term = logChoose + passed * lp + (n - passed) * lq
        var total = term
        for (i in passed until n) {
            term += ln((n - i).toDouble()) - ln((i + 1).toDouble()) + lp - lq
            val max = maxOf(total, term)
            total = max + ln1p(exp(minOf(total, term) - max))
        }
        return total
    }

    data class Wald(val p0: Double, val p1: Double, val alpha: Double, val beta: Double, val maxTrials: Int) {
        init {
            require(p0 > 0 && p0 < p1 && p1 < 1)
            require(alpha > 0 && beta > 0 && alpha + beta < 1)
            require(maxTrials > 0)
        }
    }

    enum class Decision { SUPPORT_P0, SUPPORT_P1, NEEDS_MORE, INCONCLUSIVE, INSUFFICIENT_EVIDENCE }
    data class Sequential(val decision: Decision, val evaluated: Int)

    /** Sequential decision freezes at the first boundary; a capped run cannot become a forced pass. */
    fun sequential(plan: Wald, trials: List<Verdict>): Sequential {
        val upper = ln1p(-plan.beta) - ln(plan.alpha)
        val lower = ln(plan.beta) - ln1p(-plan.alpha)
        val pass = ln(plan.p1) - ln(plan.p0)
        val fail = ln1p(-plan.p1) - ln1p(-plan.p0)
        var llr = 0.0
        var evaluated = 0
        for (index in 0 until minOf(plan.maxTrials, trials.size)) {
            val v = trials[index]
            if (v == Verdict.NOT_APPLICABLE) continue
            if (v == Verdict.INSUFFICIENT_EVIDENCE) return Sequential(Decision.INSUFFICIENT_EVIDENCE, evaluated)
            evaluated++
            llr += if (v == Verdict.PASS) pass else fail
            if (llr >= upper) return Sequential(Decision.SUPPORT_P1, evaluated)
            if (llr <= lower) return Sequential(Decision.SUPPORT_P0, evaluated)
        }
        return Sequential(if (trials.size >= plan.maxTrials) Decision.INCONCLUSIVE else Decision.NEEDS_MORE, evaluated)
    }
}
