package org.ecangi.agent.iaaa.metacog

import org.ecangi.agent.iaaa.metacog.EffectAnswer.Companion.direction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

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

    @Test fun `bad data is refused`() {
        assertThrows(IllegalArgumentException::class.java) { ObservedTable(listOf("x"), mapOf(listOf(1) to -1.0)) }
        assertThrows(IllegalArgumentException::class.java) { ObservedTable(listOf("x"), mapOf(listOf(1, 2) to 1.0)) }
        assertThrows(IllegalArgumentException::class.java) { ObservedTable(listOf("x"), mapOf(listOf(1) to 0.0)) }
    }

    @Test fun `finds the true effect on the CLadder models where the data allow it, and says so where they do not`() {
        val score = CladderBench.run(checkNotNull(javaClass.getResource("/metacog/cladder_models.txt")).readText())
        println(score.table())
        assertEquals(0, score.engineWrong)
        assertEquals(540, score.engineRight)
        assertEquals(60, score.engineUnknown)
        assertTrue(score.seeingRight == 360)
    }

    @Test fun `direction ignores rounding noise`() { assertEquals(listOf(-1, 0, 1), listOf(-0.2, 1e-12, 0.2).map(::direction)) }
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

    private fun one(line: String, s: Score) {
        val (_, name, arrows, params, truthText) = line.split("|", limit = 3).let { a ->
            val rest = a[2]; val first = rest.substringBefore("|"); val tail = rest.substringAfter("|")
            listOf(a[0], a[1], first, tail.substringBeforeLast("|"), tail.substringAfterLast("|"))
        }
        val truth = truthText.toDouble()
        val hidden = mapOf("frontdoor" to setOf("V1"), "IV" to setOf("V1"), "arrowhead" to setOf("V2"))[name].orEmpty()
        val graph = CausalGraph(arrows.split(",").map { it.substringBefore("->") to it.substringAfter("->") }, hidden = hidden)
        val tables = params.split(";").associate { p ->
            val head = p.substringBefore("="); val values = p.substringAfter("=").split(",").map { it.toDouble() }
            head.substringBefore("|") to (head.substringAfter("|", "").split(",").filter { it.isNotEmpty() } to values)
        }
        val seen = (graph.variables - hidden).sorted()
        val rows = HashMap<List<Int>, Double>()
        val all = graph.variables.toList()
        for (bits in 0 until (1 shl all.size)) {
            val v = all.withIndex().associate { (i, n) -> n to (bits shr i and 1) }
            val weight = tables.entries.fold(1.0) { w, (n, t) ->
                val p = t.second[t.first.fold(0) { i, parent -> i * 2 + v.getValue(parent) }]
                w * if (v.getValue(n) == 1) p else 1 - p
            }
            rows.merge(seen.map { v.getValue(it) }, weight, Double::plus)
        }
        val table = ObservedTable(seen, rows)
        val count = s.byGraph.getOrPut(name) { IntArray(4) }
        count[0]++
        when (val a = CausalEffect(graph, table).of("X", "Y")) {
            is EffectAnswer.Unknown -> { s.engineUnknown++; count[2]++ }
            is EffectAnswer.Known -> if (kotlin.math.abs(a.effect - truth) < TOLERANCE) { s.engineRight++; count[1]++ } else s.engineWrong++
        }
        val apparent = table.probability(mapOf("Y" to 1), mapOf("X" to 1))!! - table.probability(mapOf("Y" to 1), mapOf("X" to 0))!!
        if (kotlin.math.abs(apparent - truth) < TOLERANCE) { s.seeingRight++; count[3]++ } else s.seeingWrong++
        if (direction(apparent) != direction(truth)) s.seeingWrongDirection++
    }
}
