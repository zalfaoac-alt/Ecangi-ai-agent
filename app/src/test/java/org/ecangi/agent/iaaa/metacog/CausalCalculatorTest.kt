package org.ecangi.agent.iaaa.metacog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CausalCalculatorTest {
    private fun query(kind: CausalKind) = CausalQuery(kind, "X", "Y", emptyMap(), emptySet(),
        null, CausalComparison.GT, 0.0, null)

    @Test fun backdoorEffectDiffersFromEffectOnTreatedWithConfounding() {
        val graph = CausalGraph(listOf("Z" to "X", "Z" to "Y", "X" to "Y"))
        val facts = listOf(
            ProbabilityFact(mapOf("Z" to 1), emptyMap(), 0.5),
            ProbabilityFact(mapOf("Z" to 1), mapOf("X" to 1), 0.8),
            ProbabilityFact(mapOf("Y" to 1), mapOf("Z" to 0, "X" to 0), 0.1),
            ProbabilityFact(mapOf("Y" to 1), mapOf("Z" to 0, "X" to 1), 0.3),
            ProbabilityFact(mapOf("Y" to 1), mapOf("Z" to 1, "X" to 0), 0.2),
            ProbabilityFact(mapOf("Y" to 1), mapOf("Z" to 1, "X" to 1), 0.8)
        )
        val calculator = CausalCalculator(graph, facts)
        assertEquals(0.4, calculator.evaluate(query(CausalKind.ATE))!!, 1e-9)
        assertEquals(0.52, calculator.evaluate(query(CausalKind.ETT))!!, 1e-9)
        assertNull(CausalCalculator(graph, facts.dropLast(1)).evaluate(query(CausalKind.ATE)))
    }

    @Test fun jointAndMarginalYieldAssociationWithoutAssumingIndependence() {
        val graph = CausalGraph(listOf("X" to "Y"))
        val facts = listOf(
            ProbabilityFact(mapOf("X" to 1), emptyMap(), 0.25),
            ProbabilityFact(mapOf("X" to 1, "Y" to 1), emptyMap(), 0.2),
            ProbabilityFact(mapOf("X" to 0, "Y" to 1), emptyMap(), 0.3)
        )
        val calculator = CausalCalculator(graph, facts)
        assertEquals(0.4, calculator.evaluate(query(CausalKind.ASSOCIATION))!!, 1e-9)
        assertEquals(0.5, calculator.evaluate(query(CausalKind.MARGINAL).copy(cause = null))!!, 1e-9)
        assertNull(CausalCalculator(graph, facts.take(1)).evaluate(query(CausalKind.ASSOCIATION)))
    }
}
