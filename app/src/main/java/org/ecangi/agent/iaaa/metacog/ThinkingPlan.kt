package org.ecangi.agent.iaaa.metacog

import org.ecangi.agent.iaaa.learning.LearningStats

/** What kind of question it is. The model says so when it asks for careful thinking; no word list decides it. */
enum class TaskKind { CALCULATION, LOGIC, CAUSAL, COMPARISON, FACT, OPEN }

enum class Stakes { LOW, NORMAL, HIGH }

data class TaskProfile(val kind: TaskKind, val stakes: Stakes = Stakes.NORMAL, val canBeChecked: Boolean = false)

/** Different ways to attack one question. Different methods make different mistakes more often than repeats do. */
enum class Strategy(val instruction: String) {
    DIRECT("Answer the question step by step."),
    DECOMPOSE("Split the question into the smallest parts that can be answered alone, answer each, then combine them."),
    BACKWARD("Start from what a correct answer must satisfy, and work backwards to the only answer that satisfies it."),
    FORMAL("Write the question as variables, equations or rules first. Solve only that written form."),
    REFUTE("Take the most obvious answer, try to prove it wrong with a concrete counter-example, then answer."),
}

/** [maxPaths] bounds the model calls; [confidence] is where agreement is enough to stop early. */
data class Effort(val maxPaths: Int, val confidence: Double)

object ThinkingPlan {
    private const val FEW = 3
    private const val SOME = 5
    private const val MANY = 8
    private const val SURE = 0.9
    private const val VERY_SURE = 0.95

    /**
     * More paths where they are known to help. For a question of fact they do not: models repeat the same wrong fact,
     * and a vote only makes it sound surer (arXiv 2603.06612). Such a question gets one path and needs a source.
     */
    fun effort(task: TaskProfile): Effort = when {
        task.kind == TaskKind.FACT -> Effort(1, VERY_SURE)
        task.stakes == Stakes.HIGH -> Effort(MANY, VERY_SURE)
        task.stakes == Stakes.LOW -> Effort(FEW, SURE)
        else -> Effort(SOME, SURE)
    }

    /** The order before Eagle has any experience of its own. */
    fun firstOrder(kind: TaskKind): List<Strategy> = when (kind) {
        TaskKind.CALCULATION ->
            listOf(Strategy.FORMAL, Strategy.DECOMPOSE, Strategy.BACKWARD, Strategy.DIRECT, Strategy.REFUTE)
        TaskKind.LOGIC ->
            listOf(Strategy.FORMAL, Strategy.REFUTE, Strategy.BACKWARD, Strategy.DECOMPOSE, Strategy.DIRECT)
        TaskKind.CAUSAL ->
            listOf(Strategy.FORMAL, Strategy.REFUTE, Strategy.DECOMPOSE, Strategy.DIRECT, Strategy.BACKWARD)
        TaskKind.COMPARISON ->
            listOf(Strategy.DECOMPOSE, Strategy.REFUTE, Strategy.DIRECT, Strategy.FORMAL, Strategy.BACKWARD)
        TaskKind.FACT, TaskKind.OPEN ->
            listOf(Strategy.DIRECT, Strategy.REFUTE, Strategy.DECOMPOSE, Strategy.BACKWARD, Strategy.FORMAL)
    }
}

/** Right and wrong answers of one strategy, counted only where a decisive check ruled. */
data class Tally(val right: Int = 0, val wrong: Int = 0) { val total get() = right + wrong }

/**
 * Which strategy worked for which kind of question. A bandit in the sense of Meta-Reasoner (arXiv 2502.19918), without
 * randomness: the strategy with the highest upper bound of the Wilson interval goes first (the interval is the one
 * Eagle's learning already uses). Agreement never counts as success here; only a decisive check does, otherwise the
 * strategies that repeat a popular mistake would be rewarded.
 */
class StrategyBook(initial: Map<Pair<TaskKind, Strategy>, Tally> = emptyMap()) {
    private val tallies = HashMap(initial)

    @Synchronized fun record(kind: TaskKind, strategy: Strategy, right: Boolean) {
        val old = tallies[kind to strategy] ?: Tally()
        tallies[kind to strategy] = if (right) old.copy(right = old.right + 1) else old.copy(wrong = old.wrong + 1)
    }

    @Synchronized fun snapshot(): Map<Pair<TaskKind, Strategy>, Tally> = HashMap(tallies)

    @Synchronized fun order(kind: TaskKind): List<Strategy> =
        ThinkingPlan.firstOrder(kind).sortedByDescending { s ->
            val t = tallies[kind to s] ?: Tally()
            LearningStats.interval(t.right, t.total).endInclusive
        }
}
