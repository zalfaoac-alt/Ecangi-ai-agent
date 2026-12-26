package org.ecangi.agent.iaaa.metacog

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs

internal typealias Event = Map<String, Int>

internal data class ProbabilityFact(val event: Event, val given: Event, val p: Double, val radius: Double = 0.0) {
    val lower get() = (p - radius).coerceAtLeast(0.0)
    val upper get() = (p + radius).coerceAtMost(1.0)
}

internal enum class CausalKind {
    ATE, ETT, NDE, NIE, MARGINAL, ASSOCIATION, BACKDOOR, COLLIDER, SEPARATED, CAUSAL_PATH, COUNTERFACTUAL
}
internal enum class CausalComparison { LT, GT, EQ, LE, GE }

internal data class CausalQuery(val kind: CausalKind, val cause: String?, val outcome: String,
                               val given: Event, val adjust: Set<String>, val mediator: String?,
                               val comparison: CausalComparison, val threshold: Double, val intervention: Int?,
                               val alternative: Set<String>? = null, val mediators: Set<String> = emptySet())

/** Parsed model interpretation, not verified input. Never fill missing probabilities with defaults. */
internal class CausalForm private constructor(
    private val graph: CausalGraph, private val facts: List<ProbabilityFact>, private val query: CausalQuery
) {
    fun answer(): String? = CausalCalculator(graph, facts).bounds(query)?.let { range ->
        fun comparison(value: Double): Boolean {
            val delta = value - query.threshold
            return when (query.comparison) {
                CausalComparison.LT -> delta < -EPSILON
                CausalComparison.GT -> delta > EPSILON
                CausalComparison.EQ -> abs(delta) <= EPSILON
                CausalComparison.LE -> delta <= EPSILON
                CausalComparison.GE -> delta >= -EPSILON
            }
        }
        val low = comparison(range.low)
        val high = comparison(range.high)
        val containsEquality = range.low <= query.threshold + EPSILON && range.high >= query.threshold - EPSILON
        val ambiguousEquality = query.comparison == CausalComparison.EQ && !low && containsEquality
        if (low != high || ambiguousEquality) null
        else if (low) "yes" else "no"
    }

    companion object {
        private const val LIMIT = 16_384
        private const val MAX_VARIABLES = 8
        private const val MAX_FACTS = 256
        private const val MAX_RADIUS = 0.5
        internal const val EPSILON = 1e-9

        fun parse(raw: String, requirePrecision: Boolean = false): CausalForm? = try {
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
            val facts = facts(json.getJSONArray("probabilities"), variables, requirePrecision)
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

        private fun facts(raw: JSONArray, names: Set<String>, requirePrecision: Boolean): List<ProbabilityFact> {
            require(raw.length() <= MAX_FACTS)
            val items = List(raw.length()) { i ->
                val row = raw.getJSONObject(i)
                require(!requirePrecision || row.has("radius"))
                require(row.keys().asSequence().toSet() in setOf(setOf("event", "given", "p"),
                    setOf("event", "given", "p", "radius")))
                val event = event(row.getJSONObject("event"), names)
                val given = event(row.getJSONObject("given"), names)
                val value = row.get("p") as? Number ?: error("Probability must be a number")
                require(event.isNotEmpty() && event.keys.none { it in given } && value.toDouble() in 0.0..1.0)
                val radius = if (row.has("radius")) (row.get("radius") as? Number)?.toDouble()
                    ?: error("Radius must be a number") else 0.0
                require(radius.isFinite() && radius in 0.0..MAX_RADIUS)
                ProbabilityFact(event, given, value.toDouble(), radius)
            }
            require(items.map { it.event to it.given }.distinct().size == items.size)
            val byKey = items.associateBy { it.event to it.given }
            items.filter { it.event.size == 1 }.forEach {
                val (key, value) = it.event.entries.single()
                val complement = byKey[mapOf(key to 1 - value) to it.given]
                require(complement == null || it.lower + complement.lower <= 1 + EPSILON &&
                    it.upper + complement.upper >= 1 - EPSILON)
            }
            return items
        }

        private fun query(raw: JSONObject, names: Set<String>): CausalQuery {
            val keys = raw.keys().asSequence().toSet()
            require(keys.containsAll(setOf("kind", "outcome", "comparison", "threshold")))
            require(keys.all { it in setOf("kind", "cause", "outcome", "given", "adjust", "mediator",
                "comparison", "threshold", "intervention", "alternative", "mediators") })
            val kind = CausalKind.valueOf(raw.getString("kind"))
            val given = if (raw.has("given")) event(raw.getJSONObject("given"), names) else emptyMap()
            val adjust = if (raw.has("adjust")) names(raw.getJSONArray("adjust")) else emptySet()
            val threshold = (raw.get("threshold") as? Number ?: error("Threshold")).toDouble()
            val intervention = if (raw.has("intervention")) raw.get("intervention") as? Int
                ?: error("Intervention") else null
            val query = CausalQuery(kind, optionalName(raw, "cause"), raw.get("outcome") as? String ?: error("Outcome"),
                given, adjust, optionalName(raw, "mediator"), CausalComparison.valueOf(raw.getString("comparison")),
                threshold, intervention,
                if (raw.has("alternative")) names(raw.getJSONArray("alternative")) else null,
                if (raw.has("mediators")) names(raw.getJSONArray("mediators"))
                else setOfNotNull(optionalName(raw, "mediator")))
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
            require(q.alternative?.all { it in names && it !in setOf(q.cause, q.outcome) } != false)
            require(q.mediators.all { it in names && it !in setOf(q.cause, q.outcome) })
            require(q.kind == CausalKind.MARGINAL || q.cause != null)
            require(q.kind !in setOf(CausalKind.NDE, CausalKind.NIE) || q.mediators.isNotEmpty())
            validateRoles(q, keys)
        }

        private fun validateRoles(q: CausalQuery, keys: Set<String>) {
            val common = setOf("kind", "outcome", "comparison", "threshold")
            val extra = when (q.kind) {
                CausalKind.MARGINAL -> if ("given" in keys) setOf("given") else emptySet()
                CausalKind.ASSOCIATION -> setOf("cause", "given")
                CausalKind.BACKDOOR -> setOf("cause", "adjust") +
                    if ("alternative" in keys) setOf("alternative") else emptySet()
                CausalKind.COLLIDER, CausalKind.SEPARATED -> setOf("cause", "adjust")
                CausalKind.NDE, CausalKind.NIE -> setOf("cause", if ("mediators" in keys) "mediators" else "mediator")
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
