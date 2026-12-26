package org.ecangi.agent.iaaa.metacog

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs

internal typealias Event = Map<String, Int>

internal data class ProbabilityFact(val event: Event, val given: Event, val p: Double)

internal enum class CausalKind {
    ATE, ETT, NDE, NIE, MARGINAL, ASSOCIATION, BACKDOOR, COLLIDER, SEPARATED, CAUSAL_PATH, COUNTERFACTUAL
}
internal enum class CausalComparison { LT, GT, EQ, LE, GE }

internal data class CausalQuery(val kind: CausalKind, val cause: String?, val outcome: String,
                               val given: Event, val adjust: Set<String>, val mediator: String?,
                               val comparison: CausalComparison, val threshold: Double, val intervention: Int?)

/** Parsed model interpretation, not verified input. Never fill missing probabilities with defaults. */
internal class CausalForm private constructor(
    private val graph: CausalGraph, private val facts: List<ProbabilityFact>, private val query: CausalQuery
) {
    fun answer(): String? = CausalCalculator(graph, facts).evaluate(query)?.let { value ->
        val delta = value - query.threshold
        val yes = when (query.comparison) {
            CausalComparison.LT -> delta < -EPSILON
            CausalComparison.GT -> delta > EPSILON
            CausalComparison.EQ -> abs(delta) <= EPSILON
            CausalComparison.LE -> delta <= EPSILON
            CausalComparison.GE -> delta >= -EPSILON
        }
        if (yes) "yes" else "no"
    }

    companion object {
        private const val LIMIT = 16_384
        private const val MAX_VARIABLES = 8
        private const val MAX_FACTS = 256
        internal const val EPSILON = 1e-9

        fun parse(raw: String): CausalForm? = try {
            val text = raw.trim()
            require(text.length in 2..LIMIT && text.first() == '{' && text.last() == '}')
            require(ModelPaths.closing(text, 0) == text.lastIndex)
            val json = JSONObject(text)
            val fields = setOf("variables", "arrows", "hidden", "probabilities", "query")
            require(json.keys().asSequence().toSet() == fields)
            val variables = names(json.getJSONArray("variables"))
            require(variables.isNotEmpty() && variables.size <= MAX_VARIABLES)
            val hidden = names(json.getJSONArray("hidden"))
            val arrows = arrows(json.getJSONArray("arrows"), variables)
            require(hidden.all { it in variables })
            val graph = CausalGraph(arrows, variables, hidden)
            val facts = facts(json.getJSONArray("probabilities"), variables)
            val query = query(json.getJSONObject("query"), variables)
            CausalForm(graph, facts, query)
        } catch (_: Exception) {
            null
        }

        private fun names(raw: JSONArray): Set<String> {
            val items = List(raw.length()) { raw.get(it) as? String ?: error("Name must be a string") }
            val valid = items.all { it.matches(Regex("[A-Za-z][A-Za-z0-9_]{0,31}")) }
            require(items.distinct().size == items.size && valid)
            return items.toSet()
        }

        private fun arrows(raw: JSONArray, variables: Set<String>): List<Pair<String, String>> {
            val pairs = List(raw.length()) { i ->
                val pair = raw.getJSONArray(i)
                require(pair.length() == 2)
                val from = pair.get(0) as? String ?: error("Invalid arrow")
                val to = pair.get(1) as? String ?: error("Invalid arrow")
                require(from in variables && to in variables)
                from to to
            }
            require(pairs.distinct().size == pairs.size)
            return pairs
        }

        private fun event(raw: JSONObject, names: Set<String>): Event = raw.keys().asSequence().associateWith { key ->
            val value = raw.get(key)
            require(key in names && value is Int && value in 0..1)
            value
        }

        private fun facts(raw: JSONArray, names: Set<String>): List<ProbabilityFact> {
            require(raw.length() <= MAX_FACTS)
            val items = List(raw.length()) { i ->
                val row = raw.getJSONObject(i)
                require(row.keys().asSequence().toSet() == setOf("event", "given", "p"))
                val event = event(row.getJSONObject("event"), names)
                val given = event(row.getJSONObject("given"), names)
                val value = row.get("p") as? Number ?: error("Probability must be a number")
                require(event.isNotEmpty() && event.keys.none { it in given } && value.toDouble() in 0.0..1.0)
                ProbabilityFact(event, given, value.toDouble())
            }
            require(items.map { it.event to it.given }.distinct().size == items.size)
            val byKey = items.associate { (it.event to it.given) to it.p }
            items.filter { it.event.size == 1 }.forEach {
                val (key, value) = it.event.entries.single()
                val complement = byKey[mapOf(key to 1 - value) to it.given]
                require(complement == null || abs(it.p + complement - 1) <= EPSILON)
            }
            return items
        }

        private fun query(raw: JSONObject, names: Set<String>): CausalQuery {
            val keys = raw.keys().asSequence().toSet()
            require(keys.containsAll(setOf("kind", "outcome", "comparison", "threshold")))
            require(keys.all { it in setOf("kind", "cause", "outcome", "given", "adjust", "mediator",
                "comparison", "threshold", "intervention") })
            val kind = CausalKind.valueOf(raw.getString("kind"))
            val given = if (raw.has("given")) event(raw.getJSONObject("given"), names) else emptyMap()
            val adjust = if (raw.has("adjust")) names(raw.getJSONArray("adjust")) else emptySet()
            val threshold = (raw.get("threshold") as? Number ?: error("Threshold")).toDouble()
            val intervention = if (raw.has("intervention")) raw.get("intervention") as? Int
                ?: error("Intervention") else null
            val query = CausalQuery(kind, optionalName(raw, "cause"), raw.get("outcome") as? String ?: error("Outcome"),
                given, adjust, optionalName(raw, "mediator"), CausalComparison.valueOf(raw.getString("comparison")),
                threshold, intervention)
            validateQuery(query, keys, names)
            return query
        }

        private fun optionalName(raw: JSONObject, field: String): String? =
            if (raw.has(field)) raw.get(field) as? String ?: error("Invalid name") else null

        private fun validateQuery(q: CausalQuery, keys: Set<String>, names: Set<String>) {
            require(q.outcome in names && q.threshold in -1.0..1.0)
            require(q.cause == null || q.cause in names && q.cause != q.outcome)
            require(q.mediator == null || q.mediator in names && q.mediator !in setOf(q.cause, q.outcome))
            require(q.adjust.all { it in names })
            require(q.kind == CausalKind.MARGINAL || q.cause != null)
            require(q.kind !in setOf(CausalKind.NDE, CausalKind.NIE) || q.mediator != null)
            validateRoles(q, keys)
        }

        private fun validateRoles(q: CausalQuery, keys: Set<String>) {
            val common = setOf("kind", "outcome", "comparison", "threshold")
            val extra = when (q.kind) {
                CausalKind.MARGINAL -> if ("given" in keys) setOf("given") else emptySet()
                CausalKind.ASSOCIATION -> setOf("cause", "given")
                CausalKind.BACKDOOR, CausalKind.COLLIDER, CausalKind.SEPARATED -> setOf("cause", "adjust")
                CausalKind.NDE, CausalKind.NIE -> setOf("cause", "mediator")
                CausalKind.COUNTERFACTUAL -> setOf("cause", "given", "intervention")
                else -> setOf("cause")
            }
            require(keys == common + extra)
            require(q.cause !in q.adjust && q.outcome !in q.adjust)
            if (q.kind == CausalKind.COUNTERFACTUAL) require(q.intervention in 0..1)
            else require(q.cause !in q.given && q.outcome !in q.given)
        }
    }
}
