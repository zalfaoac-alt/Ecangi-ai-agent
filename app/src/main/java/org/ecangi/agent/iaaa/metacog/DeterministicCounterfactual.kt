package org.ecangi.agent.iaaa.metacog

/**
 * Abduction, action, prediction for a deterministic binary DAG. Unobserved roots are enumerated,
 * not assigned a distribution. A mixed or incompletely specified counterfactual remains unknown.
 */
internal class DeterministicCounterfactual(private val graph: CausalGraph, private val facts: List<ProbabilityFact>) {
    fun evaluate(q: CausalQuery): Double? {
        val roots = graph.variables.filter { graph.parentsOf(it).isEmpty() }
        val worlds = roots.fold(listOf(emptyMap<String, Int>())) { rows, variable ->
            rows.flatMap { row -> (0..1).map { row + (variable to it) } }
        }
        val feasibility = ProbabilityFeasibility(graph.variables, facts)
        return if (!feasibility.feasible()) null else evaluatePossible(q, worlds, feasibility, roots.toSet())
    }

    private fun evaluatePossible(q: CausalQuery, worlds: List<Event>, feasibility: ProbabilityFeasibility,
                                 roots: Set<String>): Double? {
        val supports = worlds.map { root -> root to feasibility.support(root) }
        val possible = supports.filter { it.second == ProbabilityFeasibility.Support.POSSIBLE }
            .map { (root, _) -> predict(root, emptyMap()) }
        if (supports.any { it.second == ProbabilityFeasibility.Support.UNKNOWN } ||
            possible.any { it == null }) return null
        val matches = possible.filterNotNull().filter { row ->
            q.given.all { (key, value) -> row[key] == value }
        }
        val intervention = mapOf(requireNotNull(q.cause) to requireNotNull(q.intervention))
        val outcomes = matches.map { row -> predict(row.filterKeys { it in roots }, intervention)?.get(q.outcome) }
        return if (outcomes.any { it == null }) null else outcomes.distinct().singleOrNull()?.toDouble()
    }

    private fun predict(roots: Event, action: Event): Event? {
        val result = (roots + action).toMutableMap()
        val waiting = (graph.variables - result.keys).toMutableSet()
        while (waiting.isNotEmpty()) {
            val next = waiting.first { result.keys.containsAll(graph.parentsOf(it)) }
            val values = result.filterKeys { it in graph.parentsOf(next) }
            val determined = facts.singleOrNull { it.event == mapOf(next to 1) && it.given == values }
                ?.takeIf { it.radius == 0.0 }?.p
            if (determined != 0.0 && determined != 1.0) return null
            result[next] = determined.toInt()
            waiting.remove(next)
        }
        return result
    }
}
