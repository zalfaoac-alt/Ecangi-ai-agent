package org.ecangi.agent.iaaa.improve

import kotlin.random.Random

/** A typed deterministic simulator; data only, no generated code, memory or external calls. */
internal data class SandboxTask(
    val id: String, val category: String, val requiredPaths: Int, val requiredRetrieval: Int,
    val maxEffort: Int, val minReviewThreshold: Int
) {
    init {
        require(id.isNotBlank() && id.length <= 80 && category.isNotBlank() && category.length <= 80)
        require(requiredPaths in 1..4 && requiredRetrieval in 1..4 && maxEffort in 2..8)
        require(minReviewThreshold in 80..100)
    }

    fun evaluate(settings: StrategySettings): Boolean =
        settings.paths >= requiredPaths && settings.retrievalDepth >= requiredRetrieval &&
            settings.paths + settings.retrievalDepth <= maxEffort &&
            settings.reviewThreshold >= minReviewThreshold

    /** Different labels alone must not make duplicate fixtures count as independent. */
    fun fingerprint(): String = listOf(requiredPaths, requiredRetrieval, maxEffort, minReviewThreshold)
        .joinToString("|")
}

internal object StrategySearch {
    data class Result(val candidate: StrategySettings?, val evaluations: Int, val comparisonPasses: Int?)
    data class Comparison(val random: Result, val halving: Result, val chosen: StrategySettings?)
    private class Stopped : Exception()

    /** Fixed predeclared 64 evaluations each, 8 seeded candidates, 16 training cases. */
    fun compare(training: List<SandboxTask>, budget: Int, seed: Long, stop: () -> Boolean): Comparison {
        require(budget == 64 && training.size == 16 && training.map { it.id }.distinct().size == 16)
        val tasks = training.toList().shuffled(Random(seed))
        val candidates = StrategySettings.domain().shuffled(Random(seed xor 0x51L)).take(8)
        val random = search(tasks, candidates, budget, stop, false)
        if (random.candidate == null) return Comparison(random, Result(null, 0, null), null)
        val halving = search(tasks, candidates, budget, stop, true)
        val chosen = if (halving.candidate == null || stop()) null else
            if (requireNotNull(halving.comparisonPasses) > requireNotNull(random.comparisonPasses))
                halving.candidate else random.candidate
        return Comparison(random, halving, chosen)
    }

    private fun search(tasks: List<SandboxTask>, candidates: List<StrategySettings>, budget: Int,
                       stop: () -> Boolean, halving: Boolean): Result {
        var used = 0
        fun evaluate(candidate: StrategySettings, subset: List<SandboxTask>): Int = subset.count {
            if (stop() || used == budget) throw Stopped()
            used++
            val passed = it.evaluate(candidate)
            if (stop()) throw Stopped()
            passed
        }
        val scores = candidates.associateWith { 0 }.toMutableMap()
        fun score(active: List<StrategySettings>, from: Int, to: Int): List<StrategySettings> {
            active.forEach { scores[it] = scores.getValue(it) + evaluate(it, tasks.subList(from, to)) }
            return active.sortedByDescending { scores.getValue(it) }
        }
        return try {
            val winner = if (halving) {
                // 8*3 + 4*4 + 2*4 =48 before the identical 16-case training comparison.
                val four = score(candidates, 0, 3).take(4)
                val two = score(four, 3, 7).take(2)
                score(two, 7, 11).first()
            } else {
                score(candidates, 0, 6).first()
            }
            val finalPasses = evaluate(winner, tasks)
            Result(winner, used, finalPasses)
        } catch (_: Stopped) { Result(null, used, null) }
    }
}
