package org.ecangi.agent.iaaa.metacog

import kotlin.math.abs
import kotlin.math.sign

/** Joint frequencies of measured variables: each row gives one value per variable and its weight. */
class ObservedTable(val variables: List<String>, rows: Map<List<Int>, Double>) {
    private val total = rows.values.sum()
    private val cells: List<Pair<Map<String, Int>, Double>>

    init {
        require(variables.isNotEmpty() && variables.distinct().size == variables.size)
        require(rows.isNotEmpty() && rows.keys.all { it.size == variables.size }) { "Rows do not match the variables" }
        require(rows.values.all { it.isFinite() && it >= 0 } && total > 0) { "Weights must be zero or more" }
        cells = rows.map { (values, weight) -> variables.zip(values).toMap() to weight / total }
    }

    fun probability(event: Map<String, Int>): Double =
        cells.filter { (row, _) -> event.all { (k, v) -> row[k] == v } }.sumOf { it.second }

    /** Null when the condition was never observed: nothing can be said, and nothing is made up. */
    fun probability(event: Map<String, Int>, given: Map<String, Int>): Double? {
        val base = probability(given)
        val impossible = event.any { (k, v) -> given[k]?.let { it != v } ?: false }
        return if (base <= 0) null else if (impossible) 0.0 else probability(given + event) / base
    }

    /** Every combination of values of [names] that occurs in the data. */
    fun combinations(names: Set<String>): List<Map<String, Int>> =
        cells.filter { it.second > 0 }.map { (row, _) -> row.filterKeys { it in names } }.distinct()
}

enum class Route { NO_CAUSAL_PATH, BACKDOOR, FRONTDOOR }

sealed interface EffectAnswer {
    /** Chance of the outcome if the cause were set to 1, and to 0. [apparent]: the plain difference in the data. */
    data class Known(val route: Route, val through: Set<String>, val ifSet: Double, val ifNotSet: Double,
                     val apparent: Double?) : EffectAnswer {
        val effect get() = ifSet - ifNotSet
        /** What someone would conclude by mistaking the difference seen in the data for the effect. */
        val misleading get() = apparent != null && direction(apparent) != 0 && direction(apparent) != direction(effect)
    }

    /** The data and this diagram do not settle it by the criteria used here. The reason is always given. */
    data class Unknown(val reason: String) : EffectAnswer

    companion object {
        private const val MARGIN = 1e-9

        /** 1 raises, -1 lowers, 0 makes no difference. */
        fun direction(difference: Double): Int = if (abs(difference) <= MARGIN) 0 else sign(difference).toInt()
    }
}

/** The effect of doing, not of seeing: P(outcome | do(cause)) from observed data and a causal diagram. */
class CausalEffect(private val graph: CausalGraph, private val data: ObservedTable) {
    init {
        require(data.variables.all { it in graph.variables && it !in graph.hidden }) {
            "Data for an unknown or hidden variable"
        }
    }

    /** [cause] and [outcome] take the values 0 and 1. */
    fun of(cause: String, outcome: String): EffectAnswer {
        require(cause != outcome && cause in data.variables && outcome in data.variables)
        val measured = data.variables.toSet()
        val back = graph.backdoorSets(cause, outcome).filter { measured.containsAll(it) }
        val front = graph.frontdoorSets(cause, outcome).filter { measured.containsAll(it) }
        val routes = back.asSequence().map { answer(cause, outcome, Route.BACKDOOR, it, ::adjusted) } +
            front.asSequence().map { answer(cause, outcome, Route.FRONTDOOR, it, ::carried) }
        return when {
            outcome !in graph.descendants(cause) -> noPath(cause, outcome)
            back.isEmpty() && front.isEmpty() -> EffectAnswer.Unknown("No measured variables remove the confounding " +
                "(back-door and front-door criteria, sets of up to ${CausalGraph.MAX_SET}).")
            else -> routes.firstOrNull { it != null }
                ?: EffectAnswer.Unknown("Some groups never occur with both values of $cause; they cannot be compared.")
        }
    }

    private fun noPath(cause: String, outcome: String): EffectAnswer {
        val p = data.probability(mapOf(outcome to 1))
        return EffectAnswer.Known(Route.NO_CAUSAL_PATH, emptySet(), p, p, seen(cause, outcome))
    }

    private fun answer(cause: String, outcome: String, route: Route, set: Set<String>,
                       formula: (String, Int, String, Set<String>) -> Double?): EffectAnswer? {
        val one = formula(cause, 1, outcome, set)
        val zero = formula(cause, 0, outcome, set)
        return if (one == null || zero == null) null
        else EffectAnswer.Known(route, set, one, zero, seen(cause, outcome))
    }

    private fun seen(cause: String, outcome: String): Double? {
        val one = data.probability(mapOf(outcome to 1), mapOf(cause to 1))
        val zero = data.probability(mapOf(outcome to 1), mapOf(cause to 0))
        return if (one == null || zero == null) null else one - zero
    }

    /** Back-door formula: sum over z of P(y | x, z) P(z). */
    private fun adjusted(cause: String, value: Int, outcome: String, set: Set<String>): Double? =
        sum(data.combinations(set)) { z ->
            data.probability(mapOf(outcome to 1), z + (cause to value))?.times(data.probability(z))
        }

    /** Front-door formula: sum over m of P(m | x) times the sum over x' of P(y | m, x') P(x'). */
    private fun carried(cause: String, value: Int, outcome: String, set: Set<String>): Double? =
        sum(data.combinations(set)) { m ->
            val share = data.probability(m, mapOf(cause to value))
            val result = sum(data.combinations(setOf(cause))) { x ->
                data.probability(mapOf(outcome to 1), m + x)?.times(data.probability(x))
            }
            if (share == 0.0) 0.0 else if (share == null || result == null) null else share * result
        }

    private fun sum(cases: List<Map<String, Int>>, term: (Map<String, Int>) -> Double?): Double? {
        val terms = cases.map(term)
        return if (terms.any { it == null }) null else terms.sumOf { it ?: 0.0 }
    }
}
