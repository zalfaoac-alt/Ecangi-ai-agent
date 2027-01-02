package org.ecangi.agent.iaaa.foresight

import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.ToolDefinition
import org.ecangi.agent.iaaa.discovery.PatternFinder
import org.ecangi.agent.iaaa.discovery.Relation
import org.ecangi.agent.iaaa.metacog.Equation
import org.ecangi.agent.iaaa.metacog.ScenarioModel
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.json.JSONArray
import org.json.JSONObject

/** Exact calculation for "what if" and for "what goes together", on the phone, without a request to anyone. */
internal object WhatIf {
    const val SCENARIOS = "compare_scenarios"
    const val PATTERNS = "find_patterns"
    private const val SHOWN = 5
    private const val ROUND = 10_000.0

    val all: List<NativeTool> = listOf(
        tool(SCENARIOS, "Compare choices by numbers: what each leads to, and which assumption, and how far wrong, " +
            "would turn the choice around. Write down " +
            "each quantity as base + the sum of cause times weight, take the weights from facts or say that they are your assumption, name the outcome that " +
            "matters, and give each scenario the quantities it fixes. With actual (every quantity as it really was) it also answers what would have been. " +
            "Use it whenever he weighs money, time or quantities, and tell him the turning point, not only the winner.",
            """{"type":"object","properties":{"quantities":{"type":"array","items":{"type":"object","properties":{"name":{"type":"string"},"base":{"type":"number"},"causes":{"type":"object","additionalProperties":{"type":"number"}}},"required":["name","base"]}},"outcome":{"type":"string"},"scenarios":{"type":"object","additionalProperties":{"type":"object","additionalProperties":{"type":"number"}}},"actual":{"type":"object","additionalProperties":{"type":"number"}}},"required":["quantities","outcome","scenarios"]}""", ::scenarios),
        tool(PATTERNS, "Find which measured things move together in a table of numbers (at least 20 complete rows), " +
            "of any shape and not only straight lines. What is " +
            "noticed in one half of the rows counts only if it shows again in the other half. It is never a proof of cause.",
            """{"type":"object","properties":{"columns":{"type":"object","additionalProperties":{"type":"array","items":{"type":"number"}}}},"required":["columns"]}""", ::patterns))

    private fun tool(name: String, description: String, schema: String, run: (JSONObject) -> JSONObject) =
        object : NativeTool {
        override val definition = ToolDefinition(name, description, JSONObject(schema))
        override suspend fun execute(arguments: JSONObject): String =
            try { run(arguments).toString() }
            catch (e: IllegalArgumentException) { ScreenPolicy.error("INVALID_ARGUMENT", e.message.orEmpty()) }
            catch (e: org.json.JSONException) { ScreenPolicy.error("INVALID_ARGUMENT", e.message.orEmpty()) }
    }

    private fun scenarios(a: JSONObject): JSONObject {
        val rows = a.getJSONArray("quantities")
        val model = ScenarioModel((0 until rows.length()).map { rows.getJSONObject(it) }
            .associate { it.getString("name") to Equation(it.getDouble("base"), numbers(it.optJSONObject("causes"))) })
        val asked = a.getJSONObject("scenarios")
        val sets = asked.keys().asSequence().associateWith { numbers(asked.getJSONObject(it)) }
        val outcome = a.getString("outcome")
        val compared = model.compare(outcome, sets)
        return JSONObject().put("outcome", outcome)
            .put("ranked", JSONArray(compared.ranked.map { JSONObject().put("scenario", it.name)
                .put(outcome, round(it.outcome)).put("values", json(it.values)) }))
            .put("turning_points", JSONArray(compared.tippingPoints.take(SHOWN).map { JSONObject().put("assumption",
                "${it.cause} -> ${it.effect}")
                .put("now", round(it.now)).put("choice_turns_at", round(it.flipsAt)) })).put(
                    "turning_points_in_all", compared.tippingPoints.size).apply {
                a.optJSONObject("actual")?.let { real ->
                    val was = numbers(real)
                    put("would_have_been", JSONObject().also {
                        o -> sets.forEach { (name, set) -> o.put(name, json(model.wouldHaveBeen(was, set))) } })
                }
            }
    }

    private fun patterns(a: JSONObject): JSONObject {
        val columns = a.getJSONObject("columns")
        val found = PatternFinder().find(columns.keys().asSequence().associateWith { name ->
            columns.getJSONArray(name).let { c -> (0 until c.length()).map(c::getDouble) } }, seed = 1)
        fun rows(all: List<Relation>) = JSONArray(all.map { JSONObject().put("between", it.first + " / " + it.second)
            .put("strength_0_to_1", round(it.strength)) })
        return JSONObject().put("seen_twice", rows(found.confirmed)).put("seen_once_only", rows(found.notConfirmed))
            .put("pairs_looked_at", found.pairsLookedAt).put("note", "Moving together is not causing.")
    }

    private fun numbers(o: JSONObject?): Map<String, Double> = o?.keys()?.asSequence()
        ?.associateWith { o.getDouble(it) }.orEmpty()
    private fun json(values: Map<String, Double>) = JSONObject().also {
        o -> values.forEach { (k, v) -> o.put(k, round(v)) } }
    private fun round(v: Double) = Math.round(v * ROUND) / ROUND
}
