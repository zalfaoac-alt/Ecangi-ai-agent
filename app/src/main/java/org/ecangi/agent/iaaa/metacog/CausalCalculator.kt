package org.ecangi.agent.iaaa.metacog

import kotlin.math.abs

/** Partial probability oracle: use only supplied facts and elementary probability identities. */
internal class CausalCalculator(private val graph: CausalGraph, private val facts: List<ProbabilityFact>) {
    private val probabilities = PartialProbabilities(graph.variables, facts)

    fun evaluate(q: CausalQuery): Double? {
        val x = q.cause
        return when (q.kind) {
            CausalKind.MARGINAL -> probabilities.get(mapOf(q.outcome to 1), q.given)
            CausalKind.ASSOCIATION -> difference(probabilities.get(mapOf(q.outcome to 1),
                q.given + (requireNotNull(x) to 1)), probabilities.get(mapOf(q.outcome to 1), q.given + (x to 0)))
            CausalKind.ATE -> effect(requireNotNull(x), q.outcome, false)
            CausalKind.ETT -> effect(requireNotNull(x), q.outcome, true)
            CausalKind.NDE, CausalKind.NIE -> mediated(q)
            CausalKind.BACKDOOR -> if (graph.isBackdoorSet(requireNotNull(x), q.outcome, q.adjust)) 1.0 else 0.0
            CausalKind.COLLIDER -> collider(requireNotNull(x), q.outcome, q.adjust)
            CausalKind.SEPARATED -> if (graph.separated(setOf(requireNotNull(x)), setOf(q.outcome), q.adjust))
                1.0 else 0.0
            CausalKind.CAUSAL_PATH -> if (q.outcome in graph.descendants(requireNotNull(x))) 1.0 else 0.0
            CausalKind.COUNTERFACTUAL -> DeterministicCounterfactual(graph, facts).evaluate(q)
        }
    }

    private fun collider(x: String, y: String, given: Set<String>): Double {
        val independent = graph.separated(setOf(x), setOf(y), emptySet())
        val connected = !graph.separated(setOf(x), setOf(y), given)
        return if (independent && connected) 1.0 else 0.0
    }

    /** Existing back-door criterion, and existing exact joint-table engine when all joint cells were supplied. */
    private fun effect(x: String, y: String, treated: Boolean): Double? =
        if (y !in graph.descendants(x)) 0.0
        else jointEffect(x, y, treated) ?: graph.backdoorSets(x, y).firstNotNullOfOrNull { adjustment ->
            difference(adjusted(x, y, 1, adjustment, treated), adjusted(x, y, 0, adjustment, treated))
        }

    private fun jointEffect(x: String, y: String, treated: Boolean): Double? {
        val table = if (treated) null else completeTable()
        return table?.let { (CausalEffect(graph, it).of(x, y) as? EffectAnswer.Known)?.effect }
    }

    private fun completeTable(): ObservedTable? {
        val names = graph.variables.toList().sorted()
        val cells = assignments(names.toSet()).associate { row ->
            names.map { row.getValue(it) } to facts.singleOrNull { it.event == row && it.given.isEmpty() }?.p
        }
        if (cells.values.any { it == null }) return null
        val weights = cells.mapValues { requireNotNull(it.value) }
        return if (abs(weights.values.sum() - 1.0) <= CausalForm.EPSILON && graph.hidden.isEmpty())
            ObservedTable(names, weights) else null
    }

    private fun adjusted(x: String, y: String, value: Int, adjustment: Set<String>, treated: Boolean): Double? {
        val terms = assignments(adjustment).map { z ->
            val share = probabilities.get(z, if (treated) mapOf(x to 1) else emptyMap())
            if (share == 0.0) 0.0 else probabilities.get(mapOf(y to 1), z + (x to value))?.let { p -> share?.times(p) }
        }
        return total(terms)
    }

    /** Standard mediation formula only under a fully specified three-variable observed DAG without confounding. */
    private fun mediated(q: CausalQuery): Double? {
        val x = requireNotNull(q.cause)
        val m = requireNotNull(q.mediator)
        val y = q.outcome
        val observed = graph.variables == setOf(x, m, y) && graph.hidden.isEmpty()
        val clean = graph.parentsOf(x).isEmpty() && graph.parentsOf(m) == setOf(x)
        val admissible = observed && clean && graph.parentsOf(y).all { it in setOf(x, m) }
        val direct = q.kind == CausalKind.NDE
        return when {
            !admissible -> null
            x !in graph.parentsOf(y) -> if (direct) 0.0 else effect(x, y, false)
            m !in graph.parentsOf(y) -> if (direct) effect(x, y, false) else 0.0
            else -> difference(mediation(x, m, y, 1, if (direct) 0 else 1),
                mediation(x, m, y, if (direct) 0 else 1, 0))
        }
    }

    private fun mediation(x: String, m: String, y: String, outcomeArm: Int, mediatorArm: Int): Double? =
        total((0..1).map { value ->
            val share = probabilities.get(mapOf(m to value), mapOf(x to mediatorArm))
            if (share == 0.0) 0.0 else probabilities.get(mapOf(y to 1), mapOf(x to outcomeArm, m to value))
                ?.let { share?.times(it) }
        })

    private fun assignments(names: Set<String>): List<Event> =
        names.sorted().fold(listOf(emptyMap())) { rows, name ->
            rows.flatMap { row -> (0..1).map { row + (name to it) } }
        }

}

private fun total(values: List<Double?>): Double? =
    if (values.any { it == null }) null else values.filterNotNull().sum()
private fun difference(a: Double?, b: Double?): Double? = if (a == null || b == null) null else a - b

/** Small bounded exact derivation, no independence assumptions or imputation. */
private class PartialProbabilities(private val names: Set<String>, facts: List<ProbabilityFact>) {
    private val values = facts.associate { (it.event to it.given) to it.p }

    fun get(event: Event, given: Event = emptyMap()): Double? = derive(event, given, MAX_DEPTH, mutableSetOf())

    private companion object { const val MAX_DEPTH = 3 }

    private fun derive(event: Event, given: Event, depth: Int, active: MutableSet<Pair<Event, Event>>): Double? {
        val conflict = event.any { (key, value) -> given[key]?.let { it != value } == true }
        val target = event.filterKeys { it !in given }
        val impossible = given.isNotEmpty() && direct(given, emptyMap()) == 0.0
        return when {
            impossible -> null
            conflict -> 0.0
            target.isEmpty() -> 1.0
            else -> resolved(target, given, depth, active)
        }
    }

    private fun resolved(target: Event, given: Event, depth: Int, active: MutableSet<Pair<Event, Event>>): Double? {
        val key = target to given
        if (!active.add(key)) return null
        val result = direct(target, given) ?: if (depth > 0) derived(target, given, depth, active) else null
        active.remove(key)
        return result?.takeIf { it.isFinite() && it >= -CausalForm.EPSILON && it <= 1 + CausalForm.EPSILON }
            ?.coerceIn(0.0, 1.0)
    }

    private fun direct(event: Event, given: Event): Double? =
        values[event to given] ?: if (event.size == 1) {
            val (key, value) = event.entries.single()
            values[mapOf(key to 1 - value) to given]?.let { 1 - it }
        } else null

    private fun derived(event: Event, given: Event, depth: Int, active: MutableSet<Pair<Event, Event>>): Double? {
        fun read(e: Event, g: Event) = derive(e, g, depth - 1, active)
        return conditional(event, given, ::read) ?: product(event, given, ::read)
            ?: marginal(event, given, ::read)
    }

    private fun conditional(event: Event, given: Event, read: (Event, Event) -> Double?): Double? {
        val base = if (given.isEmpty()) null else read(given, emptyMap())
        val joint = if (base == null || base <= 0) null else read(event + given, emptyMap())
        return if (base != null && joint != null) joint / base else null
    }

    private fun product(event: Event, given: Event, read: (Event, Event) -> Double?): Double? {
        if (event.size <= 1) return null
        val choice = event.entries.first()
        val e = mapOf(choice.key to choice.value)
        val first = read(e, given)
        val next = read(event - choice.key, given + e)
        return if (first == 0.0 || first != null && next != null) first * (next ?: 0.0) else null
    }

    private fun marginal(event: Event, given: Event, read: (Event, Event) -> Double?): Double? =
        (names - event.keys - given.keys).firstNotNullOfOrNull { name ->
            val pair = (0..1).map { value ->
                val condition = mapOf(name to value)
                val share = read(condition, given)
                if (share == 0.0) 0.0 else read(event, given + condition)?.let { share?.times(it) }
            }
            if (pair.any { it == null }) null else pair.filterNotNull().sum()
        }
}
