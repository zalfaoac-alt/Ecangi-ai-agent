package org.ecangi.agent.iaaa.metacog

import kotlin.math.abs

/** Outward conservative interval arithmetic; dependencies may widen bounds, never narrow them. */
internal data class ProbabilityRange(val low: Double, val high: Double) {
    val point get() = if (low == high) low else null
    operator fun plus(other: ProbabilityRange) = ProbabilityRange(low + other.low, high + other.high)
    operator fun minus(other: ProbabilityRange) = ProbabilityRange(low - other.high, high - other.low)
    operator fun times(other: ProbabilityRange): ProbabilityRange {
        val endpoints = listOf(low * other.low, low * other.high, high * other.low, high * other.high)
        return ProbabilityRange(endpoints.min(), endpoints.max())
    }
    operator fun div(other: ProbabilityRange): ProbabilityRange? = if (other.low <= 0) null
        else this * ProbabilityRange(1 / other.high, 1 / other.low)
    fun probability(): ProbabilityRange? = if (high < -CausalForm.EPSILON || low > 1 + CausalForm.EPSILON) null
        else ProbabilityRange(low.coerceIn(0.0, 1.0), high.coerceIn(0.0, 1.0))
    companion object {
        val UNKNOWN = ProbabilityRange(0.0, 1.0)
        fun exact(value: Double) = ProbabilityRange(value, value)
    }
}

private fun exact(value: Double) = ProbabilityRange.exact(value)

/** Partial probability oracle: use only supplied facts and elementary probability identities. */
internal class CausalCalculator(private val graph: CausalGraph, private val facts: List<ProbabilityFact>) {
    private val feasibility = ProbabilityFeasibility(graph.variables, facts)
    private val probabilities = PartialProbabilities(graph.variables, facts, feasibility)
    private val consistent by lazy { feasibility.feasible() }

    fun evaluate(q: CausalQuery): Double? = bounds(q)?.point

    fun bounds(q: CausalQuery): ProbabilityRange? {
        if (!consistent) return null
        val x = q.cause
        return when (q.kind) {
            CausalKind.MARGINAL -> probabilities.get(mapOf(q.outcome to 1), q.given)
            CausalKind.ASSOCIATION -> difference(probabilities.get(mapOf(q.outcome to 1),
                q.given + (requireNotNull(x) to 1)), probabilities.get(mapOf(q.outcome to 1), q.given + (x to 0)))
            CausalKind.ATE -> effect(requireNotNull(x), q.outcome, false)
            CausalKind.ETT -> effect(requireNotNull(x), q.outcome, true)
            CausalKind.NDE, CausalKind.NIE -> mediated(q)
            CausalKind.BACKDOOR -> backdoor(graph, q, requireNotNull(x))
            CausalKind.COLLIDER -> collider(graph, requireNotNull(x), q.outcome, q.adjust)
            CausalKind.SEPARATED -> if (graph.separated(setOf(requireNotNull(x)), setOf(q.outcome), q.adjust))
                exact(1.0) else exact(0.0)
            CausalKind.CAUSAL_PATH -> if (q.outcome in graph.descendants(requireNotNull(x))) exact(1.0) else exact(0.0)
            CausalKind.COUNTERFACTUAL -> DeterministicCounterfactual(graph, facts).evaluate(q)?.let(::exact)
        }
    }

    /** Existing back-door criterion, and existing exact joint-table engine when all joint cells were supplied. */
    private fun effect(x: String, y: String, treated: Boolean): ProbabilityRange? =
        if (y !in graph.descendants(x)) exact(0.0)
        else jointEffect(x, y, treated) ?: graph.backdoorSets(x, y).firstNotNullOfOrNull { adjustment ->
            adjustedEffect(x, y, adjustment, treated)
        } ?: graph.frontdoorSets(x, y).firstNotNullOfOrNull { mediators ->
            frontdoor(x, y, mediators, treated)
        }

    private fun jointEffect(x: String, y: String, treated: Boolean): ProbabilityRange? {
        val table = if (treated || facts.any { it.radius != 0.0 }) null else completeTable()
        return table?.let { (CausalEffect(graph, it).of(x, y) as? EffectAnswer.Known)?.effect }?.let(::exact)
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

    private fun adjustedEffect(x: String, y: String, adjustment: Set<String>, treated: Boolean): ProbabilityRange? {
        val rows = assignments(adjustment)
        val given = if (treated) mapOf(x to 1) else emptyMap()
        val shares = rows.map { probabilities.get(it, given) }
        val changes = rows.map { z ->
            difference(probabilities.get(mapOf(y to 1), z + (x to 1)),
                probabilities.get(mapOf(y to 1), z + (x to 0)))
        }
        return weighted(changes, shares, treated)
    }

    /** Sum of mediator probability differences times outcome expectation under the front-door criterion. */
    private fun frontdoor(x: String, y: String, mediators: Set<String>, treated: Boolean): ProbabilityRange? {
        val rows = assignments(mediators)
        val changes = rows.map { m ->
            difference(probabilities.get(m, mapOf(x to 1)), probabilities.get(m, mapOf(x to 0)))
        }
        val byArm = (0..1).map { arm ->
            val results = rows.map { m -> probabilities.get(mapOf(y to 1), m + (x to arm)) }
            total(changes.zip(results).map { (change, result) ->
                if (change?.point == 0.0) exact(0.0)
                else if (change != null && result != null) change * result else null
            })
        }
        return if (treated) byArm[1]
            else weighted(byArm, (0..1).map { probabilities.get(mapOf(x to it)) }, true)
    }

    /** Standard natural effects; direct paths bypassing the mediator set must not be called fully mediated. */
    private fun mediated(q: CausalQuery): ProbabilityRange? {
        val x = requireNotNull(q.cause)
        val y = q.outcome
        val mediators = q.mediators + setOfNotNull(q.mediator)
        val direct = q.kind == CausalKind.NDE
        val without = CausalGraph(graph.variables.flatMap { v -> graph.parentsOf(v).map { it to v } }
            .filter { (a, b) -> a !in mediators && b !in mediators }, graph.variables)
        val allMediated = y !in without.descendants(x)
        val admissible = mediationAdmissible(x, y, mediators)
        return when {
            allMediated && (admissible || mediators in graph.frontdoorSets(x, y)) ->
                if (direct) exact(0.0) else effect(x, y, false)
            !admissible || mediators.size != 1 -> null
            mediators.single() !in graph.parentsOf(y) -> if (direct) effect(x, y, false) else exact(0.0)
            direct -> difference(mediation(x, mediators.single(), y, 1, 0),
                mediation(x, mediators.single(), y, 0, 0))
            else -> difference(mediation(x, mediators.single(), y, 0, 1),
                mediation(x, mediators.single(), y, 0, 0))
        }
    }

    private fun mediationAdmissible(x: String, y: String, mediators: Set<String>): Boolean {
        val observed = graph.variables == mediators + x + y && graph.hidden.isEmpty()
        val clean = graph.parentsOf(x).isEmpty() && mediators.all { graph.parentsOf(it) == setOf(x) }
        return observed && clean && graph.parentsOf(y).all { it in mediators + x }
    }

    private fun mediation(x: String, m: String, y: String, outcomeArm: Int, mediatorArm: Int): ProbabilityRange? =
        weighted((0..1).map { value -> probabilities.get(mapOf(y to 1), mapOf(x to outcomeArm, m to value)) },
            (0..1).map { value -> probabilities.get(mapOf(m to value), mapOf(x to mediatorArm)) }, false)


}

/** A weighted average is always inside the convex hull of supported terms, even with unknown weights. */
private fun weighted(values: List<ProbabilityRange?>, weights: List<ProbabilityRange?>,
                     missingWeightAllowed: Boolean): ProbabilityRange? {
    val pairs = values.zip(weights.map { it ?: ProbabilityRange.UNKNOWN }).filter { it.second.high > 0.0 }
    val missing = !missingWeightAllowed && weights.any { it == null }
    if (missing || pairs.isEmpty() || pairs.any { it.first == null }) return null
    val hull = ProbabilityRange(pairs.minOf { requireNotNull(it.first).low },
        pairs.maxOf { requireNotNull(it.first).high })
    val sum = pairs.map { (v, w) -> requireNotNull(v) * w }.reduce(ProbabilityRange::plus)
    val low = maxOf(hull.low, sum.low)
    val high = minOf(hull.high, sum.high)
    return if (low <= high) ProbabilityRange(low, high) else null
}

private fun assignments(names: Set<String>): List<Event> =
    names.sorted().fold(listOf(emptyMap())) { rows, name ->
        rows.flatMap { row -> (0..1).map { row + (name to it) } }
    }

private fun backdoor(graph: CausalGraph, q: CausalQuery, x: String): ProbabilityRange? {
    // A graphical adjustment criterion cannot recommend a variable that is unobserved.
    if ((q.adjust + q.alternative.orEmpty()).any { it in graph.hidden }) return null
    val first = graph.isBackdoorSet(x, q.outcome, q.adjust)
    val second = q.alternative?.let { graph.isBackdoorSet(x, q.outcome, it) }
    return if (second == first) null else exact(if (first) 1.0 else 0.0)
}

private fun collider(graph: CausalGraph, x: String, y: String, given: Set<String>): ProbabilityRange {
    val independent = graph.separated(setOf(x), setOf(y), emptySet())
    val connected = !graph.separated(setOf(x), setOf(y), given)
    return exact(if (independent && connected) 1.0 else 0.0)
}

private fun total(values: List<ProbabilityRange?>): ProbabilityRange? =
    if (values.any { it == null }) null else values.filterNotNull().fold(exact(0.0), ProbabilityRange::plus)
private fun difference(a: ProbabilityRange?, b: ProbabilityRange?): ProbabilityRange? =
    if (a == null || b == null) null else a - b

/** Small bounded exact derivation, no independence assumptions or imputation. */
private class PartialProbabilities(private val names: Set<String>, facts: List<ProbabilityFact>,
                                   private val feasibility: ProbabilityFeasibility) {
    private val values = facts.associate { (it.event to it.given) to ProbabilityRange(it.lower, it.upper) }

    fun get(event: Event, given: Event = emptyMap()): ProbabilityRange? =
        derive(event, given, MAX_DEPTH, mutableSetOf())

    private companion object { const val MAX_DEPTH = 3 }

    private fun derive(event: Event, given: Event, depth: Int,
                        active: MutableSet<Pair<Event, Event>>): ProbabilityRange? {
        val conflict = event.any { (key, value) -> given[key]?.let { it != value } == true }
        val target = event.filterKeys { it !in given }
        val impossible = given.isNotEmpty() && !feasibility.possible(given)
        return when {
            impossible -> null
            conflict -> exact(0.0)
            target.isEmpty() -> exact(1.0)
            else -> resolved(target, given, depth, active)
        }
    }

    private fun resolved(target: Event, given: Event, depth: Int,
                        active: MutableSet<Pair<Event, Event>>): ProbabilityRange? {
        val key = target to given
        if (!active.add(key)) return null
        val result = direct(target, given) ?: if (depth > 0) derived(target, given, depth, active) else null
        active.remove(key)
        return result?.probability()
    }

    private fun direct(event: Event, given: Event): ProbabilityRange? =
        values[event to given] ?: if (event.size == 1) {
            val (key, value) = event.entries.single()
            values[mapOf(key to 1 - value) to given]?.let { exact(1.0) - it }
        } else null

    private fun derived(event: Event, given: Event, depth: Int,
                        active: MutableSet<Pair<Event, Event>>): ProbabilityRange? {
        fun read(e: Event, g: Event) = derive(e, g, depth - 1, active)
        return conditional(event, given, ::read) ?: product(event, given, ::read)
            ?: marginal(event, given, ::read)
    }

    private fun conditional(event: Event, given: Event, read: (Event, Event) -> ProbabilityRange?): ProbabilityRange? {
        val base = if (given.isEmpty()) null else read(given, emptyMap())
        val joint = if (base == null || base.low <= 0) null else read(event + given, emptyMap())
        return if (base != null && joint != null) joint / base else null
    }

    private fun product(event: Event, given: Event, read: (Event, Event) -> ProbabilityRange?): ProbabilityRange? {
        if (event.size <= 1) return null
        val choice = event.entries.first()
        val e = mapOf(choice.key to choice.value)
        val first = read(e, given)
        val next = read(event - choice.key, given + e)
        return if (first?.point == 0.0 || first != null && next != null)
            requireNotNull(first) * (next ?: exact(0.0)) else null
    }

    private fun marginal(event: Event, given: Event, read: (Event, Event) -> ProbabilityRange?): ProbabilityRange? =
        (names - event.keys - given.keys).firstNotNullOfOrNull { name ->
            val pair = (0..1).map { value ->
                val condition = mapOf(name to value)
                val share = read(condition, given)
                if (share?.point == 0.0) exact(0.0) else read(event, given + condition)?.let { share?.times(it) }
            }
            total(pair)
        }
}
