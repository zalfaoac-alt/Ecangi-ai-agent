package org.ecangi.agent.iaaa.improve

import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.ln1p

internal enum class GateVerdict { PROPOSED, REJECTED, REFUSED, STOPPED }

/** The case list never reaches a search candidate; consume before assessing so stop also consumes the attempt. */
internal class OneUseHoldout(tasks: List<SandboxTask>) {
    private val cases = tasks.toList()
    private var consumed = false

    @Synchronized
    internal fun take(): List<SandboxTask>? {
        if (consumed) return null
        consumed = true
        return cases
    }
}

internal object PairedGate {
    data class Outcome(val verdict: GateVerdict, val baselinePassed: Int = 0, val candidatePassed: Int = 0,
                       val sample: Int = 0, val adjustedP: Double? = null, val regressed: Set<String> = emptySet())
    private data class PairResult(val category: String, val old: Boolean, val new: Boolean)

    /** One fixed synthetic comparison. Sign-test assumptions need independent, representative real holdout cases. */
    fun evaluate(baseline: StrategySettings, candidate: StrategySettings, training: List<SandboxTask>,
                 holdout: OneUseHoldout, candidatesTried: Int, protected: Set<String>, stop: () -> Boolean): Outcome {
        val tasks = holdout.take() ?: return Outcome(GateVerdict.REFUSED)
        if (stop()) return Outcome(GateVerdict.STOPPED)
        val ids = training.map { it.id }.toSet()
        val definitions = training.map { it.fingerprint() }.toSet()
        if (candidatesTried !in 1..StrategySettings.domain().size || tasks.size !in 1..2000 ||
            tasks.map { it.id }.distinct().size != tasks.size ||
            tasks.map { it.fingerprint() }.distinct().size != tasks.size ||
            tasks.any { it.id in ids || it.fingerprint() in definitions } ||
            protected.isEmpty() || !tasks.map { it.category }.containsAll(protected)) return Outcome(GateVerdict.REFUSED)
        val paired = mutableListOf<PairResult>()
        for (task in tasks) {
            if (stop()) return Outcome(GateVerdict.STOPPED)
            val old = task.evaluate(baseline)
            if (stop()) return Outcome(GateVerdict.STOPPED)
            val new = task.evaluate(candidate)
            if (stop()) return Outcome(GateVerdict.STOPPED)
            paired += PairResult(task.category, old, new)
        }
        val old = paired.count { it.old }
        val new = paired.count { it.new }
        val wins = paired.count { it.new && !it.old }
        val losses = paired.count { it.old && !it.new }
        // Zero protected-case losses (stronger than zero net loss within a category).
        val regressed = paired.filter { it.category in protected && it.old && !it.new }.map { it.category }.toSet()
        val p = (upperTail(wins, wins + losses) * candidatesTried).coerceAtMost(1.0)
        val proposed = regressed.isEmpty() && new > old && p < 0.05 && !stop()
        return Outcome(if (proposed) GateVerdict.PROPOSED else if (stop()) GateVerdict.STOPPED else GateVerdict.REJECTED,
            old, new, paired.size, p, regressed)
    }

    /** Exact binomial one-sided sign test, in log-space, with Bonferroni correction above. */
    private fun upperTail(wins: Int, discordant: Int): Double {
        if (wins == 0) return 1.0
        var term = -discordant * ln(2.0)
        for (i in 0 until wins) term += ln((discordant - i).toDouble()) - ln((i + 1).toDouble())
        var sum = term
        for (i in wins until discordant) {
            term += ln((discordant - i).toDouble()) - ln((i + 1).toDouble())
            val max = maxOf(sum, term)
            sum = max + ln1p(exp(minOf(sum, term) - max))
        }
        return exp(sum).coerceIn(0.0, 1.0)
    }
}
