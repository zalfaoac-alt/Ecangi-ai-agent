package org.ecangi.agent.iaaa.improve

import kotlin.random.Random

/** Trusted fixture identity: fingerprint binds content, not mutable labels. */
internal interface EvaluationTask {
    val id: String
    val category: String
    fun fingerprint(): String
}

/** Adapter runs only in an independently controlled offline sandbox. Cost is measured by that adapter. */
internal fun interface StrategyEvaluator {
    fun evaluate(settings: StrategySettings, task: EvaluationTask, seed: Long): Evaluation
}

internal data class Evaluation(val passed: Boolean, val cost: Long) {
    init { require(cost >= 0) }
}

internal data class CaseCost(val taskDigest: String, val settings: StrategySettings, val cost: Long)

internal const val MAX_CASES = 2000
private const val MAX_CANDIDATES = 64
private const val MAX_FAMILY_SIZE = 80
private const val MAX_CASE_COST = 1_000_000L
private const val MAX_TOTAL_COST = 1_000_000_000L
private const val MAX_EFFORT = 8
private const val MAX_LABEL = 80
private const val DOMAIN_SEED_SALT = 0x51L

internal data class CostLimits(val case: Long, val method: Long, val holdout: Long, val increase: Long)

internal class SearchPlan(
    val trainingSize: Int, val candidateCount: Int, val randomCases: Int,
    halvingCases: List<Int>, val seed: Long, val limits: CostLimits
) {
    private val stages = halvingCases.toList()
    val rounds: List<Int> get() = stages.toList()
    val budget = candidateCount * randomCases + trainingSize

    init {
        require(trainingSize in 1..MAX_CASES && candidateCount in 2..MAX_CANDIDATES &&
            Integer.bitCount(candidateCount) == 1)
        require(randomCases in 1..trainingSize && rounds.all { it > 0 })
        require(rounds.size == Integer.numberOfTrailingZeros(candidateCount))
        require(rounds.sumOf { it.toLong() } <= trainingSize)
        require(rounds.withIndex().sumOf { (index, n) -> n.toLong() * (candidateCount shr index) } ==
            candidateCount.toLong() * randomCases)
        require(limits.case in 1..MAX_CASE_COST && limits.method in 1..MAX_TOTAL_COST &&
            limits.holdout in 1..MAX_TOTAL_COST && limits.increase in 0..limits.holdout)
    }

    fun gatePlan(): HoldoutPlan = HoldoutPlan(candidateCount, seed, limits.case, limits.holdout, limits.increase)

    fun evidence(): String = listOf(trainingSize, candidateCount, randomCases, rounds.joinToString(","),
        seed, limits.case, limits.method, limits.holdout, limits.increase, budget).joinToString("|")
}

internal data class HoldoutPlan(
    val candidatesTried: Int, val seed: Long, val maxCaseCost: Long,
    val maxHoldoutCost: Long, val maxCostIncrease: Long
) {
    init {
        require(candidatesTried in 1..MAX_FAMILY_SIZE && maxCaseCost in 1..MAX_CASE_COST)
        require(maxHoldoutCost in 1..MAX_TOTAL_COST && maxCostIncrease in 0..maxHoldoutCost)
    }
}

internal data class SandboxTask(
    override val id: String, override val category: String, val requiredPaths: Int, val requiredRetrieval: Int,
    val maxEffort: Int, val minReviewThreshold: Int
) : EvaluationTask {
    init {
        require(id.isNotBlank() && id.length <= MAX_LABEL && category.isNotBlank() && category.length <= MAX_LABEL)
        require(requiredPaths in MIN_PATHS..MAX_PATHS &&
            requiredRetrieval in MIN_PATHS..MAX_PATHS && maxEffort in 2..MAX_EFFORT)
        require(minReviewThreshold in MIN_REVIEW..MAX_REVIEW)
    }

    fun evaluate(settings: StrategySettings): Boolean =
        settings.paths >= requiredPaths && settings.retrievalDepth >= requiredRetrieval &&
            settings.paths + settings.retrievalDepth <= maxEffort &&
            settings.reviewThreshold >= minReviewThreshold

    override fun fingerprint(): String = listOf(requiredPaths, requiredRetrieval, maxEffort, minReviewThreshold)
        .joinToString("|")
}

internal object StrategySearch {
    data class Result(val candidate: StrategySettings?, val evaluations: Int, val comparisonPasses: Int?,
                      val costs: List<CaseCost> = emptyList())
    data class Comparison(val random: Result, val halving: Result, val chosen: StrategySettings?)
    private class Stopped : Exception()
    private data class SearchInput(
        val tasks: List<EvaluationTask>, val candidates: List<StrategySettings>,
        val plan: SearchPlan, val evaluator: StrategyEvaluator, val stop: () -> Boolean
    )

    fun compare(training: List<EvaluationTask>, plan: SearchPlan, domain: List<StrategySettings>,
                evaluator: StrategyEvaluator, stop: () -> Boolean): Comparison {
        require(training.size == plan.trainingSize && training.map { it.id }.distinct().size == training.size)
        require(domain.distinct().size >= plan.candidateCount)
        val tasks = training.toList().shuffled(Random(plan.seed))
        val candidates = domain.distinct().shuffled(Random(plan.seed xor DOMAIN_SEED_SALT)).take(plan.candidateCount)
        val random = search(SearchInput(tasks, candidates, plan, evaluator, stop), false)
        if (random.candidate == null) return Comparison(random, Result(null, 0, null), null)
        val halving = search(SearchInput(tasks, candidates, plan, evaluator, stop), true)
        val chosen = if (halving.candidate == null || stop()) null else
            if (requireNotNull(halving.comparisonPasses) > requireNotNull(random.comparisonPasses))
                halving.candidate else random.candidate
        return Comparison(random, halving, chosen)
    }

    private fun search(input: SearchInput, halving: Boolean): Result {
        val tasks = input.tasks
        val candidates = input.candidates
        val plan = input.plan
        val evaluator = input.evaluator
        val stop = input.stop
        var used = 0
        var total = 0L
        val costs = mutableListOf<CaseCost>()
        fun evaluate(candidate: StrategySettings, subset: List<EvaluationTask>): Int = subset.count {
            if (stop() || used == plan.budget || total >= plan.limits.method) throw Stopped()
            used++
            val sample = evaluator.evaluate(candidate, it, TrialSeeds.forTask(plan.seed, it.fingerprint()))
            costs += CaseCost(ImprovementHistory.digest(it.fingerprint()), candidate, sample.cost)
            if (sample.cost > plan.limits.case || sample.cost > plan.limits.method - total || stop()) throw Stopped()
            total += sample.cost
            sample.passed
        }
        val scores = candidates.associateWith { 0 }.toMutableMap()
        fun score(active: List<StrategySettings>, from: Int, to: Int): List<StrategySettings> {
            active.forEach { scores[it] = scores.getValue(it) + evaluate(it, tasks.subList(from, to)) }
            return active.sortedByDescending { scores.getValue(it) }
        }
        return try {
            var active = candidates
            var from = 0
            if (halving) {
                for (count in plan.rounds) {
                    active = score(active, from, from + count).take(active.size / 2)
                    from += count
                }
            } else active = score(active, 0, plan.randomCases)
            val winner = active.first()
            val finalPasses = evaluate(winner, tasks)
            Result(winner, used, finalPasses, costs.toList())
        } catch (_: Exception) { Result(null, used, null, costs.toList()) }
    }
}
