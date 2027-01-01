package org.ecangi.agent.iaaa.metacog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random
import org.json.JSONObject

class ProbabilityFeasibilityTest {
    @Test fun jointBoundsAndSupport() {
        val x = mapOf("X" to 1)
        val y = mapOf("Y" to 1)
        val feasible = ProbabilityFeasibility(setOf("X", "Y"), listOf(
            ProbabilityFact(x, emptyMap(), 0.4), ProbabilityFact(y, emptyMap(), 0.2),
            ProbabilityFact(x + y, emptyMap(), 0.0)))
        assertTrue(feasible.feasible())
        assertTrue(feasible.possible(x))
        assertFalse(feasible.possible(x + y))
        assertFalse(ProbabilityFeasibility(setOf("X", "Y"), listOf(
            ProbabilityFact(x, emptyMap(), 0.1), ProbabilityFact(x + y, emptyMap(), 0.9))).feasible())
    }
    @Test fun roundedFactsAdmitJointEvenWhenPointValuesDoNot() {
        val x = mapOf("X" to 1)
        val y = mapOf("Y" to 1)
        val exact = listOf(ProbabilityFact(x, emptyMap(), 0.49),
            ProbabilityFact(x + y, emptyMap(), 0.50))
        assertFalse(ProbabilityFeasibility(setOf("X", "Y"), exact).feasible())
        assertTrue(ProbabilityFeasibility(setOf("X", "Y"), exact.map { it.copy(radius = 0.01) }).feasible())
    }
    @Test fun randomPositiveJointTablesHaveValidCertificatesAndAllCellsPossible() {
        val random = Random(42)
        repeat(30) {
            val rows = (0..7).map { i -> mapOf("X" to (i and 1), "Y" to ((i shr 1) and 1),
                "Z" to ((i shr 2) and 1)) }
            val weights = List(8) { random.nextInt(1, 100).toDouble() }
            val facts = rows.zip(weights).map { (row, weight) ->
                ProbabilityFact(row, emptyMap(), weight / weights.sum())
            }
            val check = ProbabilityFeasibility(setOf("X", "Y", "Z"), facts)
            assertTrue(check.feasible())
            rows.forEach { assertTrue(check.possible(it)) }
        }
    }
    @Test fun comparesWithIndependentSyntheticHighsOracle() {
        val lines = requireNotNull(javaClass.getResourceAsStream("/metacog/v2_feasibility_reference.jsonl"))
            .bufferedReader().use { it.readLines() }
        assertEquals(48, lines.size)
        lines.forEach { line ->
            val row = JSONObject(line)
            val raw = row.getJSONArray("facts")
            fun event(json: JSONObject): Event = json.keys().asSequence().associateWith { json.getInt(it) }
            val facts = List(raw.length()) { i ->
                val f = raw.getJSONObject(i)
                ProbabilityFact(event(f.getJSONObject("event")), event(f.getJSONObject("given")),
                    f.getDouble("p"), f.getDouble("radius"))
            }
            assertEquals("HiGHS case ${row.getInt("case")}", row.getBoolean("feasible"),
                ProbabilityFeasibility(setOf("A", "B", "C", "D"), facts).feasible())
        }
    }

}
