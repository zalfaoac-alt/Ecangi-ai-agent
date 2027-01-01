package org.ecangi.agent.iaaa.metacog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DeterministicCounterfactualTest {
    private val graph = CausalGraph(listOf("X" to "Y", "Z" to "Y"))
    private val query = CausalQuery(CausalKind.COUNTERFACTUAL, "X", "Y", mapOf("Y" to 1),
        emptySet(), null, CausalComparison.EQ, 1.0, 0)

    private fun rules(combine: (Int, Int) -> Int) = (0..1).flatMap { x ->
        (0..1).map { z -> ProbabilityFact(mapOf("Y" to 1), mapOf("X" to x, "Z" to z),
            combine(x, z).toDouble()) }
    }

    @Test fun abductFactualRootsBeforeCounterfactualIntervention() {
        val and = DeterministicCounterfactual(graph, rules { x, z -> x * z })
        assertEquals(0.0, and.evaluate(query)!!, 0.0)
        assertNull(and.evaluate(query.copy(given = mapOf("Y" to 1, "Z" to 0))))
    }

    @Test fun mixedPossibleWorldsAreUnknownButAdditionalEvidenceCanSettleThem() {
        val or = DeterministicCounterfactual(graph, rules { x, z -> maxOf(x, z) })
        assertNull(or.evaluate(query))
        assertEquals(1.0, or.evaluate(query.copy(given = mapOf("Y" to 1, "Z" to 1)))!!, 0.0)
        assertEquals(0.0, or.evaluate(query.copy(given = mapOf("Y" to 1, "Z" to 0)))!!, 0.0)
    }

    @Test fun missingOrNondeterministicRuleNeverInventsAnIndividualAnswer() {
        val complete = rules { x, z -> x * z }
        assertNull(DeterministicCounterfactual(graph, complete.dropLast(1)).evaluate(query))
        val stochastic = complete.dropLast(1) + complete.last().copy(p = 0.5)
        assertNull(DeterministicCounterfactual(graph, stochastic).evaluate(query))
    }
}
