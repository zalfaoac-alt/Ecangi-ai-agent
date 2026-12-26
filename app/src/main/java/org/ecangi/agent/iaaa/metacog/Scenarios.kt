package org.ecangi.agent.iaaa.metacog

/** value = [base] + the sum of each cause times its weight + whatever else was going on that day. */
data class Equation(val base: Double, val weights: Map<String, Double> = emptyMap())

data class ScenarioResult(val name: String, val outcome: Double, val values: Map<String, Double>)

/** The weight of [cause] on [effect] is [now]; at [flipsAt] the best and the second scenario would change places. */
data class TippingPoint(val cause: String, val effect: String, val now: Double, val flipsAt: Double)

data class Comparison(val ranked: List<ScenarioResult>, val tippingPoints: List<TippingPoint>)

/**
 * "What if" and "what would have been" on written-down assumptions. A linear structural causal model; the
 * counterfactual follows Pearl's three steps: keep what was particular about the real case, change the decision,
 * calculate again. The numbers are only as good as the weights, so the comparison also says which weight, and how far
 * wrong, would change the choice.
 */
class ScenarioModel(private val equations: Map<String, Equation>) {
    private val order: List<String>

    init {
        val graph = CausalGraph(equations.flatMap { (v, e) -> e.weights.keys.map { it to v } }, equations.keys)
        require(graph.variables == equations.keys) { "Without an equation: ${graph.variables - equations.keys}" }
        require(equations.values.all { e -> (e.weights.values + e.base).all { it.isFinite() } })
        order = graph.variables.sortedBy { v -> equations.keys.count { v in graph.descendants(it) } }
    }

    /** Values when the variables in [set] are fixed by decision. [particular] is what else acted on each variable. */
    fun values(set: Map<String, Double>, particular: Map<String, Double> = emptyMap()): Map<String, Double> =
        calculate(equations, set, particular)

    private fun calculate(with: Map<String, Equation>, set: Map<String, Double>,
                          particular: Map<String, Double>): Map<String, Double> {
        require(equations.keys.containsAll(set.keys)) { "Unknown: ${set.keys - equations.keys}" }
        val out = LinkedHashMap<String, Double>()
        order.forEach { v ->
            val e = with.getValue(v)
            val caused = e.weights.entries.sumOf { (c, w) -> w * out.getValue(c) }
            out[v] = set[v] ?: (e.base + caused + (particular[v] ?: 0.0))
        }
        return out
    }

    /** What would have happened in this very case, had [set] been decided. It needs every value of the real case. */
    fun wouldHaveBeen(actual: Map<String, Double>, set: Map<String, Double>): Map<String, Double> {
        require(actual.keys == equations.keys) { "Not observed in the real case: ${equations.keys - actual.keys}" }
        val particular = equations.mapValues { (v, e) ->
            actual.getValue(v) - e.base - e.weights.entries.sumOf { (c, w) -> w * actual.getValue(c) }
        }
        return values(set, particular)
    }

    fun compare(outcome: String, scenarios: Map<String, Map<String, Double>>): Comparison {
        require(outcome in equations && scenarios.isNotEmpty())
        val ranked = scenarios.map { (name, set) -> values(set).let { ScenarioResult(name, it.getValue(outcome), it) } }
            .sortedByDescending { it.outcome }
        val points = if (ranked.size < 2) emptyList() else tippingPoints(outcome,
            scenarios.getValue(ranked[0].name), scenarios.getValue(ranked[1].name))
        return Comparison(ranked, points)
    }

    /**
     * No path of a diagram without circles uses an arrow twice, so the lead of one scenario over another is a straight
     * line in any single weight. Two calculations therefore give the exact point where the lead is zero.
     */
    private fun tippingPoints(outcome: String, best: Map<String, Double>,
                              next: Map<String, Double>): List<TippingPoint> =
        equations.flatMap { (effect, e) -> e.weights.map { (cause, weight) -> Triple(cause, effect, weight) } }
            .mapNotNull { (cause, effect, weight) ->
                fun lead(w: Double): Double {
                    val e = equations.getValue(effect)
                    val changed = equations + (effect to e.copy(weights = e.weights + (cause to w)))
                    return calculate(changed, best, emptyMap()).getValue(outcome) -
                        calculate(changed, next, emptyMap()).getValue(outcome)
                }
                val now = lead(weight)
                val slope = lead(weight + 1) - now
                if (slope == 0.0 || now == 0.0) null else TippingPoint(cause, effect, weight, weight - now / slope)
            }.sortedBy { kotlin.math.abs(it.flipsAt - it.now) }
}
