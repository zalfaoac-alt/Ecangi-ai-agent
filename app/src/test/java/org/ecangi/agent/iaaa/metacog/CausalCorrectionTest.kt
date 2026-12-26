package org.ecangi.agent.iaaa.metacog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CausalCorrectionTest {
    private val x = mapOf("X" to 1)
    private val y = mapOf("Y" to 1)
    private fun query(kind: CausalKind) = CausalQuery(kind, "X", "Y", emptyMap(), emptySet(),
        null, CausalComparison.GT, 0.0, null)
    private val graph = CausalGraph(listOf("X" to "Y"))
    @Test fun impossibleJointDoesNotGiveCategoricalAnswer() {
        val facts = listOf(ProbabilityFact(x, emptyMap(), 0.1), ProbabilityFact(x + y, emptyMap(), 0.9))
        assertNull(CausalCalculator(graph, facts).evaluate(query(CausalKind.MARGINAL).copy(cause = null)))
    }
    @Test fun totalProbabilityInconsistencyIsRefused() {
        val facts = listOf(ProbabilityFact(y, emptyMap(), 0.9), ProbabilityFact(y, x, 0.1),
            ProbabilityFact(y, mapOf("X" to 0), 0.1))
        assertNull(CausalCalculator(graph, facts).evaluate(query(CausalKind.MARGINAL).copy(cause = null)))
    }
    @Test fun impossibleConjunctionCannotBeConditionedOn() {
        val g = CausalGraph(listOf("X" to "Y", "Z" to "Y"))
        val facts = listOf(ProbabilityFact(x, emptyMap(), 0.0), ProbabilityFact(y, x + ("Z" to 1), 1.0))
        assertNull(CausalCalculator(g, facts).evaluate(query(CausalKind.MARGINAL)
            .copy(cause = null, given = x + ("Z" to 1))))
    }
    @Test fun impossibleRootIsNotAValidFactualWorld() {
        val facts = listOf(ProbabilityFact(x, emptyMap(), 0.0), ProbabilityFact(y, x, 1.0),
            ProbabilityFact(y, mapOf("X" to 0), 0.0))
        assertNull(CausalCalculator(graph, facts).evaluate(query(CausalKind.COUNTERFACTUAL)
            .copy(given = x, intervention = 0)))
    }
    @Test fun naturalIndirectEffectUsesUntreatedOutcomeArm() {
        val g = CausalGraph(listOf("X" to "M", "M" to "Y", "X" to "Y"))
        val m = mapOf("M" to 1)
        val facts = listOf(ProbabilityFact(m, x, 0.8), ProbabilityFact(m, mapOf("X" to 0), 0.2),
            ProbabilityFact(y, x + m, 0.1), ProbabilityFact(y, x + ("M" to 0), 0.9),
            ProbabilityFact(y, mapOf("X" to 0) + m, 0.9), ProbabilityFact(y, mapOf("X" to 0, "M" to 0), 0.1))
        assertEquals(0.48, CausalCalculator(g, facts).evaluate(query(CausalKind.NIE).copy(mediator = "M"))!!, 1e-9)
    }
}
