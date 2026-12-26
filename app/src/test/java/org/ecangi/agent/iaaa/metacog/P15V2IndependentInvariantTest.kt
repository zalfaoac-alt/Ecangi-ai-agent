package org.ecangi.agent.iaaa.metacog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Synthetic independent probability invariants, not CLadder holdout cases.
 * No production changes, provider calls, or device state.
 */
class P15V2IndependentInvariantTest {
    private fun marginal(pX: Double, pXY: Double) = """
        {"variables":["X","Y"],"arrows":[["X","Y"]],"hidden":[],
         "probabilities":[
           {"event":{"X":1},"given":{},"p":$pX},
           {"event":{"Y":1},"given":{},"p":0.2},
           {"event":{"X":1,"Y":1},"given":{},"p":$pXY}],
         "query":{"kind":"MARGINAL","outcome":"Y","comparison":"GT","threshold":0.5}}
    """.trimIndent()

    @Test fun elementaryJointBoundContradictionMustNotGiveAnAnswer() {
        // P(X and Y) can never exceed either P(X) or P(Y).
        assertEquals("no", CausalForm.parse(marginal(0.4, 0.1))?.answer())
        assertNull(CausalForm.parse(marginal(0.1, 0.9))?.answer())
    }

    private fun conditioned(rootProbability: Double) = """
        {"variables":["X","Y","Z"],"arrows":[["X","Y"],["Z","Y"]],"hidden":[],
         "probabilities":[
           {"event":{"X":1},"given":{},"p":$rootProbability},
           {"event":{"Z":1},"given":{},"p":0.5},
           {"event":{"Y":1},"given":{"X":1,"Z":1},"p":0.9}],
         "query":{"kind":"MARGINAL","outcome":"Y","given":{"X":1,"Z":1"},
                  "comparison":"GT","threshold":0.5}}
    """.trimIndent()

    @Test fun conditioningOnAnEventWithImpossibleSubsetMustRemainUnknown() {
        // X=1 has probability zero, so X=1 and Z=1 has probability zero,
        // even without an explicitly supplied probability for that conjunction.
        assertEquals("yes", CausalForm.parse(conditioned(0.5))?.answer())
        assertNull(CausalForm.parse(conditioned(0.0))?.answer())
    }

    private fun counterfactual(rootProbability: Double) = """
        {"variables":["X","Y"],"arrows":[["X","Y"]],"hidden":[],
         "probabilities":[
           {"event":{"X":1},"given":{},"p":$rootProbability},
           {"event":{"Y":1},"given":{"X":0},"p":0},
           {"event":{"Y":1},"given":{"X":1},"p":1}],
         "query":{"kind":"COUNTERFACTUAL","cause":"X","outcome":"Y","given":{"X":0},
                  "intervention":1,"comparison":"EQ","threshold":1}}
    """.trimIndent()

    @Test fun counterfactualCannotAbductAnExplicitlyImpossibleFactualRoot() {
        // The stated factual observation X=0 is possible in the control.
        assertEquals("yes", CausalForm.parse(counterfactual(0.5))?.answer())
        // With P(X=1)=1, the same factual observation has no possible world.
        assertNull(CausalForm.parse(counterfactual(1.0))?.answer())
    }
}
