package org.ecangi.agent.iaaa.metacog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotNull
import org.junit.Test

class CausalFormTest {
    private val plain = """{"variables":["X","Y"],"arrows":[["X","Y"]],"hidden":[],
        "probabilities":[{"event":{"Y":1},"given":{"X":0},"p":0.55},
        {"event":{"Y":1},"given":{"X":1},"p":0.39}],
        "query":{"kind":"ATE","cause":"X","outcome":"Y","comparison":"LT","threshold":0}}"""

    @Test fun causalEffectFromTwoGivenConditionals() {
        assertEquals("yes", CausalForm.parse(plain)?.answer())
    }

    @Test fun confoundingWithoutAdjustmentDataRemainsUnknown() {
        val confounded = plain.replace("[\"X\",\"Y\"]", "[\"X\",\"Y\",\"Z\"]", ignoreCase = false)
            .replace("[[\"X\",\"Y\",\"Z\"]]", "[[\"X\",\"Y\"],[\"Z\",\"X\"],[\"Z\",\"Y\"]]")
        assertNotNull(CausalForm.parse(confounded))
        assertNull(CausalForm.parse(confounded)?.answer())
    }

    @Test fun invalidSchemaAndIncompleteOrContradictoryFactsAreRefused() {
        assertNull(CausalForm.parse(plain + " correction: no"))
        assertNull(CausalForm.parse(plain.replace("0.55", "1.2")))
        assertNull(CausalForm.parse(plain.replace("0.39", "\"0.39\"")))
        assertNull(CausalForm.parse(plain.replace("\"hidden\":[]", "\"hidden\":[\"Unknown\"]")))
        assertNull(CausalForm.parse(plain.replace("\"X\",\"Y\"]]", "\"X\",\"X\"]]")))
        assertNull(CausalForm.parse(plain.replace("{\"event\":{\"Y\":1},\"given\":{\"X\":1},\"p\":0.39}",
            "{\"event\":{\"Y\":1},\"given\":{\"X\":0},\"p\":0.39}")))
    }
    @Test fun explicitlyImpossibleConditionCannotYieldAConditionalEffect() {
        val text = plain.replace(""""probabilities":[""", """"probabilities":[{"event":{"X":1},"given":{},"p":0},""")
        assertNull(CausalForm.parse(text)?.answer())
    }

    @Test fun contradictoryComplementOrUnusedFieldsAreRejected() {
        val text = plain.replace(""""probabilities":[""",
            """"probabilities":[{"event":{"Y":0},"given":{"X":0},"p":0.60},""")
        assertNull(CausalForm.parse(text))
        assertNull(CausalForm.parse(plain.replace(""""threshold":0""", """"threshold":0,"adjust":[]""")))
        assertNull(CausalForm.parse(plain.replace(""""threshold":0""", """"threshold":0,"given":{"Y":1}""")))
    }

    @Test fun fullJointTableReusesExistingCausalEffect() {
        val text = """{"variables":["X","Y"],"arrows":[["X","Y"]],"hidden":[],
            "probabilities":[{"event":{"X":0,"Y":0},"given":{},"p":0.4},
            {"event":{"X":0,"Y":1},"given":{},"p":0.1},
            {"event":{"X":1,"Y":0},"given":{},"p":0.2},
            {"event":{"X":1,"Y":1},"given":{},"p":0.3}],
            "query":{"kind":"ATE","cause":"X","outcome":"Y","comparison":"EQ","threshold":0.4}}"""
        assertEquals("yes", CausalForm.parse(text)?.answer())
    }

    @Test fun noPathMeansNoEffectButColliderOpensDependence() {
        val start = """{"variables":["X","C","Y"],"arrows":[["X","C"],["Y","C"]],"hidden":[],
            "probabilities":[],"query":{"kind":"ATE","cause":"X","outcome":"Y","comparison":"EQ","threshold":0}}"""
        assertEquals("yes", CausalForm.parse(start)?.answer())
        val collider = start.replace("ATE", "COLLIDER")
            .replace(""""threshold":0""", """"threshold":1,"adjust":["C"]""")
        assertEquals("yes", CausalForm.parse(collider)?.answer())
        val separated = collider.replace("COLLIDER", "SEPARATED")
        assertEquals("no", CausalForm.parse(separated)?.answer())
        assertNull(CausalForm.parse(collider.replace(""","adjust":["C"]""", "")))
    }

    @Test fun partialMediationDoesNotInventUnknownInputs() {
        val text = """{"variables":["X","M","Y"],"arrows":[["X","M"],["M","Y"],["X","Y"]],"hidden":[],
            "probabilities":[],"query":{"kind":"NDE","cause":"X","outcome":"Y","mediator":"M",
            "comparison":"GT","threshold":0}}"""
        assertNull(CausalForm.parse(text)?.answer())
    }

    @Test fun deterministicCounterfactualWithoutFullRulesStaysUnknown() {
        val text = """{"variables":["X","Y"],"arrows":[["X","Y"]],"hidden":[],
            "probabilities":[{"event":{"Y":1},"given":{"X":1},"p":1}],
            "query":{"kind":"COUNTERFACTUAL","cause":"X","outcome":"Y","given":{"X":1},
            "intervention":0,"comparison":"GT","threshold":0}}"""
        assertNull(CausalForm.parse(text)?.answer())
    }
}
