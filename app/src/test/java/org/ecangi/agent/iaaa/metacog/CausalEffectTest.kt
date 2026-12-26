package org.ecangi.agent.iaaa.metacog

import org.ecangi.agent.iaaa.metacog.EffectAnswer.Companion.direction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class CausalEffectTest {
    /** Published kidney-stone data (Charig et al., 1986): treatment A is better although it looks worse overall. */
    @Test fun `sees through Simpson's paradox`() {
        val data = ObservedTable(listOf("large", "a", "cured"), mapOf(
            listOf(0, 1, 1) to 81.0, listOf(0, 1, 0) to 6.0, listOf(1, 1, 1) to 192.0, listOf(1, 1, 0) to 71.0,
            listOf(0, 0, 1) to 234.0, listOf(0, 0, 0) to 36.0, listOf(1, 0, 1) to 55.0, listOf(1, 0, 0) to 25.0))
        val graph = CausalGraph(listOf("large" to "a", "large" to "cured", "a" to "cured"))
        val e = CausalEffect(graph, data).of("a", "cured") as EffectAnswer.Known
        assertEquals(Route.BACKDOOR, e.route)
        assertTrue(e.apparent!! < 0 && e.effect > 0 && e.misleading)
        assertEquals(0.8325, e.ifSet, 5e-4)
        assertEquals(0.7789, e.ifNotSet, 5e-4)
    }

    @Test fun `a group never seen with both choices is unknown, not zero`() {
        val data = ObservedTable(listOf("z", "x", "y"), mapOf(listOf(0, 0, 1) to 1.0, listOf(1, 1, 1) to 1.0))
        val answer = CausalEffect(CausalGraph(listOf("z" to "x", "z" to "y", "x" to "y")), data).of("x", "y")
        assertTrue(answer is EffectAnswer.Unknown)
    }

    @Test fun `an unmeasured confounder is named as unknown`() {
        val g = CausalGraph(listOf("u" to "x", "u" to "y", "x" to "y"), hidden = setOf("u"))
        val data = ObservedTable(listOf("x", "y"), mapOf(listOf(0, 0) to 1.0, listOf(1, 1) to 1.0))
        assertTrue(CausalEffect(g, data).of("x", "y") is EffectAnswer.Unknown)
    }

    @Test fun `one variable cannot have two values at once`() {
        val table = ObservedTable(listOf("x"), mapOf(listOf(0) to 1.0, listOf(1) to 3.0))
        assertEquals(0.0, table.probability(mapOf("x" to 1), mapOf("x" to 0))!!, 0.0)
        assertEquals(1.0, table.probability(mapOf("x" to 1), mapOf("x" to 1))!!, 0.0)
    }

    @Test fun `bad data is refused`() {
        assertThrows(IllegalArgumentException::class.java) { ObservedTable(listOf("x"), mapOf(listOf(1) to -1.0)) }
        assertThrows(IllegalArgumentException::class.java) { ObservedTable(listOf("x"), mapOf(listOf(1, 2) to 1.0)) }
        assertThrows(IllegalArgumentException::class.java) { ObservedTable(listOf("x"), mapOf(listOf(1) to 0.0)) }
    }

    @Test fun `finds the true effect on CLadder where the data allow it and says so where they do not`() {
        val score = CladderBench.run(checkNotNull(javaClass.getResource("/metacog/cladder_models.txt")).readText())
        println(score.table())
        assertEquals(0, score.engineWrong)
        assertEquals(540, score.engineRight)
        assertEquals(60, score.engineUnknown)
        assertTrue(score.seeingRight == 360)
    }

    @Test fun `direction ignores rounding noise`() {
        assertEquals(listOf(-1, 0, 1), listOf(-0.2, 1e-12, 0.2).map(::direction))
    }
}

/**
 * CLadder v1 (Jin et al., NeurIPS 2023, MIT): published diagrams and parameters The true effect is enumerated
 * exactly from the parameters by the fixture script; for "arrowhead" the published value itself is off by up to 0.20.
 * The engine gets only what could be observed: the variables CLadder calls unobserved are hidden from it.
 */
internal object CladderBench {
    private const val TOLERANCE = 1e-6
    class Score {
        var engineRight = 0; var engineWrong = 0; var engineUnknown = 0
        var seeingRight = 0; var seeingWrong = 0; var seeingWrongDirection = 0
        val byGraph = sortedMapOf<String, IntArray>()
        fun table() = "graph: models, engine right, engine unknown, seeing right\n" +
            byGraph.entries.joinToString("\n") { (g, n) -> "$g: ${n.joinToString()}" } +
            "\nseeing taken for doing gives the wrong direction in $seeingWrongDirection models"
    }

    fun run(text: String): Score = Score().also { s ->
        text.lines().filter { it.isNotBlank() && !it.startsWith("#") }.forEach { one(it, s) }
    }

    private val HIDDEN = mapOf("frontdoor" to setOf("V1"), "IV" to setOf("V1"), "arrowhead" to setOf("V2"))

    /** Chance that a variable is 1, for each combination of its parents. */
    private class Mechanism(text: String) {
        private val head = text.substringBefore("=")
        private val chances = text.substringAfter("=").split(",").map { it.toDouble() }
        private val parents = head.substringAfter("|", "").split(",").filter { it.isNotEmpty() }
        val name = head.substringBefore("|")
        fun chance(v: Map<String, Int>): Double {
            val p = chances[parents.fold(0) { i, parent -> i * 2 + v.getValue(parent) }]
            return if (v.getValue(name) == 1) p else 1 - p
        }
    }

    private fun observed(mechanisms: List<Mechanism>, seen: List<String>): ObservedTable {
        val rows = HashMap<List<Int>, Double>()
        for (bits in 0 until (1 shl mechanisms.size)) {
            val v = mechanisms.withIndex().associate { (i, m) -> m.name to (bits shr i and 1) }
            rows.merge(seen.map { v.getValue(it) }, mechanisms.fold(1.0) { w, m -> w * m.chance(v) }, Double::plus)
        }
        return ObservedTable(seen, rows)
    }

    private fun one(line: String, s: Score) {
        val fields = line.split("|", limit = 4)
        val hidden = HIDDEN[fields[1]].orEmpty()
        val arrows = fields[2].split(",").map { it.substringBefore("->") to it.substringAfter("->") }
        val truth = line.substringAfterLast("|").toDouble()
        val graph = CausalGraph(arrows, hidden = hidden)
        val mechanisms = fields[3].substringBeforeLast("|").split(";").map(::Mechanism)
        val table = observed(mechanisms, (graph.variables - hidden).sorted())
        val count = s.byGraph.getOrPut(fields[1]) { IntArray(4) }
        count[0]++
        val answer = CausalEffect(graph, table).of("X", "Y")
        when {
            answer !is EffectAnswer.Known -> { s.engineUnknown++; count[2]++ }
            abs(answer.effect - truth) < TOLERANCE -> { s.engineRight++; count[1]++ }
            else -> s.engineWrong++
        }
        val y = mapOf("Y" to 1)
        val apparent = table.probability(y, mapOf("X" to 1))!! - table.probability(y, mapOf("X" to 0))!!
        if (abs(apparent - truth) < TOLERANCE) { s.seeingRight++; count[3]++ } else s.seeingWrong++
        if (direction(apparent) != direction(truth)) s.seeingWrongDirection++
    }
}
