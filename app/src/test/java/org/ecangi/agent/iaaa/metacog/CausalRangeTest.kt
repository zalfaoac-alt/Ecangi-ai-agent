package org.ecangi.agent.iaaa.metacog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlinx.coroutines.runBlocking
import org.json.JSONObject

class CausalRangeTest {
    @Test fun roundedFactsNearThresholdAbstainAndSeparatedIntervalsDecide() {
        val form = """{"variables":["X","Y"],"arrows":[["X","Y"]],"hidden":[],
          "probabilities":[{"event":{"Y":1},"given":{"X":0},"p":0.50,"radius":0.005},
          {"event":{"Y":1},"given":{"X":1},"p":0.51,"radius":0.005}],
          "query":{"kind":"ATE","cause":"X","outcome":"Y","comparison":"GT","threshold":0}}"""
        assertNull(CausalForm.parse(form)?.answer())
        assertEquals("yes", CausalForm.parse(form.replace("0.51","0.53"))?.answer())
        assertNull(CausalForm.parse(form.replace("0.005","-0.1")))
        assertNull(CausalForm.parse(form.replace(",\"radius\":0.005", ""), requirePrecision = true))
        assertNotNull(CausalForm.parse(form, requirePrecision = true))
    }
    @Test fun comparativeBackdoorRequiresOneMethodToBeStrictlyBetter() {
        val form = """{"variables":["X","Y","Z"],"arrows":[["Z","X"],["Z","Y"],["X","Y"]],
          "hidden":[],"probabilities":[],"query":{"kind":"BACKDOOR","cause":"X","outcome":"Y",
          "comparison":"GT","threshold":0,"adjust":["Z"],"alternative":[]}}"""
        assertEquals("yes", CausalForm.parse(form)?.answer())
        assertNull(CausalForm.parse(form.replace("\"alternative\":[]","\"alternative\":[\"Z\"]"))?.answer())
    }
    @Test fun hiddenBackdoorAdjustmentAbstainsEvenWhenGraphCriterionHolds() {
        val arrows = listOf("U" to "X", "U" to "Y", "X" to "Y")
        val hidden = CausalGraph(arrows, hidden = setOf("U"))
        val measured = CausalGraph(arrows)
        val q = query(CausalKind.BACKDOOR).copy(adjust = setOf("U"))
        assertTrue(hidden.isBackdoorSet("X", "Y", setOf("U")))
        assertNull(CausalCalculator(hidden, emptyList()).bounds(q))
        assertEquals(1.0, CausalCalculator(measured, emptyList()).evaluate(q)!!, 0.0)
    }

    @Test fun hiddenBackdoorComparisonAbstainsForEitherAlternative() {
        val arrows = listOf("U" to "X", "U" to "Y", "X" to "Y")
        val hidden = CausalCalculator(CausalGraph(arrows, hidden = setOf("U")), emptyList())
        val measured = CausalCalculator(CausalGraph(arrows), emptyList())
        val q = query(CausalKind.BACKDOOR).copy(adjust = setOf("U"), alternative = emptySet())
        assertNull(hidden.bounds(q))
        assertNull(hidden.bounds(q.copy(adjust = emptySet(), alternative = setOf("U"))))
        assertEquals(1.0, measured.evaluate(q)!!, 0.0)
    }

    private val x = mapOf("X" to 1)
    private val y = mapOf("Y" to 1)
    private fun query(kind: CausalKind) = CausalQuery(kind, "X", "Y", emptyMap(), emptySet(),
        null, CausalComparison.GT, 0.0, null)
    @Test fun frontdoorUsesConditionalDataForAteAndEtt() {
        val g = CausalGraph(listOf("U" to "X", "U" to "Y", "X" to "M", "M" to "Y"), hidden = setOf("U"))
        val m = mapOf("M" to 1)
        val zero = mapOf("X" to 0)
        val facts = listOf(ProbabilityFact(x, emptyMap(), 0.4), ProbabilityFact(m, x, 0.8),
            ProbabilityFact(m, zero, 0.2), ProbabilityFact(y, x + m, 0.9),
            ProbabilityFact(y, x + ("M" to 0), 0.3), ProbabilityFact(y, zero + m, 0.6),
            ProbabilityFact(y, zero + ("M" to 0), 0.2))
        val c = CausalCalculator(g, facts)
        assertEquals(0.288, c.evaluate(query(CausalKind.ATE))!!, 1e-9)
        assertEquals(0.36, c.evaluate(query(CausalKind.ETT))!!, 1e-9)
        assertEquals(0.288, c.evaluate(query(CausalKind.NIE).copy(mediator = "M"))!!, 1e-9)
        val missingWeight = requireNotNull(CausalCalculator(g, facts.drop(1)).bounds(query(CausalKind.ATE)))
        assertTrue(missingWeight.low > 0.0 && missingWeight.high >= missingWeight.low)
    }
    @Test fun missingTreatedWeightCannotReverseUnanimousDirection() {
        val g = CausalGraph(listOf("Z" to "X", "Z" to "Y", "X" to "Y"))
        val facts = (0..1).flatMap { z ->
            listOf(ProbabilityFact(y, mapOf("X" to 1, "Z" to z), 0.9),
                ProbabilityFact(y, mapOf("X" to 0, "Z" to z), 0.1 + 0.2 * z))
        }
        val bounds = CausalCalculator(g, facts).bounds(query(CausalKind.ETT))
        assertTrue(requireNotNull(bounds).low > 0.0)
        val mixed = facts.dropLast(2) + listOf(ProbabilityFact(y, mapOf("X" to 1,"Z" to 1), 0.1),
            ProbabilityFact(y, mapOf("X" to 0,"Z" to 1), 0.9))
        val uncertain = requireNotNull(CausalCalculator(g, mixed).bounds(query(CausalKind.ETT)))
        assertTrue(uncertain.low < 0.0 && uncertain.high > 0.0)
    }
    @Test fun highStakesFlagSurvivesEveryResult() = runBlocking {
        val engine = DeepCausalEngine(CausalReader { null }, DeepPath { "yes" })
        assertTrue(engine.solve("q", DeepCausalPlan(Stakes.HIGH, 1)).requiresIndependentReview)
        assertTrue(engine.solve("q", DeepCausalPlan(Stakes.HIGH, 0)).requiresIndependentReview)
    }
    @Test fun twoMediatorsCarryEntireObservedEffect() {
        val graph = CausalGraph(listOf("X" to "A", "X" to "B", "A" to "Y", "B" to "Y"))
        val facts = listOf(ProbabilityFact(y, x, 0.8), ProbabilityFact(y, mapOf("X" to 0), 0.2))
        val c = CausalCalculator(graph, facts)
        assertEquals(0.6, c.evaluate(query(CausalKind.NIE).copy(mediators = setOf("A", "B")))!!, 1e-9)
        assertEquals(0.0, c.evaluate(query(CausalKind.NDE).copy(mediators = setOf("A", "B")))!!, 1e-9)
    }
    @Test fun reportRoundedConsumedCasesSeparately() {
        val rows = requireNotNull(javaClass.getResourceAsStream("/metacog/v2_development_forms.jsonl"))
            .bufferedReader().use { it.readLines().map(::JSONObject) }
        val counts = rows.groupBy { it.getString("type") }.mapValues { (_, cases) ->
            cases.map { case ->
                val form = case.getJSONObject("form")
                val facts = form.getJSONArray("probabilities")
                repeat(facts.length()) { i ->
                    facts.getJSONObject(i).put("radius",
                        if (case.getString("type") == "det-counterfactual") 0.0 else 0.005)
                }
                val result = CausalForm.parse(form.toString(), requirePrecision = true)?.answer()
                when {
                    result == null -> "unknown"
                    result == case.getString("truth") -> "right"
                    else -> "wrong"
                }
            }.groupingBy { it }.eachCount()
        }
        println("P15-v2 rounded consumed development (not holdout): $counts")
        assertEquals(20, counts.values.sumOf { it.values.sum() })
    }

}
