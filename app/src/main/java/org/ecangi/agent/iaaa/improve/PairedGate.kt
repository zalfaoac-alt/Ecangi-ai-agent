package org.ecangi.agent.iaaa.improve

import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.ln1p

internal enum class GateVerdict { PROPOSED, REJECTED, REFUSED, STOPPED }

/** The case list never reaches a search candidate; consume before assessing so stop also consumes the attempt. */
internal class OneUseHoldout(tasks: List<EvaluationTask>) {
    private val cases = tasks.toList()
    private var consumed = false

    @Synchronized
    internal fun take(): List<EvaluationTask>? {
        if (consumed) return null
        consumed = true
        return cases
    }
}

internal object PairedGate {
    private const val ALPHA = 0.05
    data class Outcome(
        val verdict: GateVerdict, val baselinePassed: Int = 0, val candidatePassed: Int = 0,
        val sample: Int = 0, val adjustedP: Double? = null, val regressed: Set<String> = emptySet(),
        val costs: List<CaseCost> = emptyList(), val baselineCost: Long = 0, val candidateCost: Long = 0
    )
    private data class PairResult(val category: String, val old: Boolean, val new: Boolean)

    data class Request(
        val baseline: StrategySettings, val candidate: StrategySettings, val training: List<EvaluationTask>,
        val holdout: OneUseHoldout, val plan: HoldoutPlan, val protected: Set<String>
    )

    private class Interrupted(val verdict: GateVerdict) : Exception()
    private class Samples {
        val pairs = mutableListOf<PairResult>()
        val costs = mutableListOf<CaseCost>()
        var baseline = 0L
        var candidate = 0L
    }

    /** One heldout decision. Assumptions need independent representative cases, not synthetic labels. */
    fun evaluate(request: Request, evaluator: StrategyEvaluator, stop: () -> Boolean): Outcome {
        val tasks = request.holdout.take()
        return when {
            tasks == null -> Outcome(GateVerdict.REFUSED)
            stop() -> Outcome(GateVerdict.STOPPED)
            !validTasks(tasks, request.training, request.protected) -> Outcome(GateVerdict.REFUSED)
            else -> collect(tasks, request, evaluator, stop)
        }
    }

    private fun collect(tasks: List<EvaluationTask>, request: Request,
                        evaluator: StrategyEvaluator, stop: () -> Boolean): Outcome {
        val samples = Samples()
        return try {
            for (task in tasks) {
                val old = measured(Measurement(samples, task, request.plan, request.baseline, true), evaluator, stop)
                val new = measured(Measurement(samples, task, request.plan, request.candidate, false), evaluator, stop)
                samples.pairs += PairResult(task.category, old.passed, new.passed)
            }
            verdict(samples, request, stop())
        } catch (e: Interrupted) {
            Outcome(e.verdict, costs = samples.costs.toList(),
                baselineCost = samples.baseline, candidateCost = samples.candidate)
        } catch (_: Exception) {
            Outcome(GateVerdict.REFUSED, costs = samples.costs.toList(),
                baselineCost = samples.baseline, candidateCost = samples.candidate)
        }
    }

    private data class Measurement(
        val samples: Samples, val task: EvaluationTask, val plan: HoldoutPlan,
        val settings: StrategySettings, val baseline: Boolean
    )

    private fun measured(m: Measurement, evaluator: StrategyEvaluator, stop: () -> Boolean): Evaluation {
        checkStop(stop)
        val total = if (m.baseline) m.samples.baseline else m.samples.candidate
        if (total >= m.plan.maxHoldoutCost) throw Interrupted(GateVerdict.REFUSED)
        val sample = evaluator.evaluate(m.settings, m.task, TrialSeeds.forTask(m.plan.seed, m.task.fingerprint()))
        m.samples.costs += CaseCost(ImprovementHistory.digest(m.task.fingerprint()), m.settings, sample.cost)
        checkStop(stop)
        if (sample.cost > m.plan.maxCaseCost || sample.cost > m.plan.maxHoldoutCost - total) {
            throw Interrupted(GateVerdict.REFUSED)
        }
        if (m.baseline) m.samples.baseline += sample.cost else m.samples.candidate += sample.cost
        return sample
    }

    private fun checkStop(stop: () -> Boolean) {
        if (stop()) throw Interrupted(GateVerdict.STOPPED)
    }

    private fun validTasks(tasks: List<EvaluationTask>, training: List<EvaluationTask>,
                           protected: Set<String>): Boolean {
        val ids = training.map { it.id }.toSet()
        val definitions = training.map { it.fingerprint() }.toSet()
        return tasks.size in 1..MAX_CASES && tasks.map { it.id }.distinct().size == tasks.size &&
            tasks.map { it.fingerprint() }.distinct().size == tasks.size &&
            tasks.none { it.id in ids || it.fingerprint() in definitions } &&
            protected.isNotEmpty() && tasks.map { it.category }.containsAll(protected)
    }

    private fun verdict(samples: Samples, request: Request, stopped: Boolean): Outcome {
        val paired = samples.pairs
        val old = paired.count { it.old }
        val new = paired.count { it.new }
        val wins = paired.count { it.new && !it.old }
        val losses = paired.count { it.old && !it.new }
        val regressed = paired.filter { it.category in request.protected && it.old && !it.new }
            .map { it.category }.toSet()
        val p = (upperTail(wins, wins + losses) * request.plan.candidatesTried).coerceAtMost(1.0)
        val costAllowed = samples.candidate - samples.baseline <= request.plan.maxCostIncrease
        val proposed = regressed.isEmpty() && new > old && p < ALPHA && costAllowed
        val result = if (stopped) GateVerdict.STOPPED else if (proposed) GateVerdict.PROPOSED else GateVerdict.REJECTED
        return Outcome(result, old, new, paired.size, p, regressed, samples.costs.toList(),
            samples.baseline, samples.candidate)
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
