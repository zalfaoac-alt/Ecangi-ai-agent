package org.ecangi.agent.iaaa.metacog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class CausalGraphTest {
    private fun graph(text: String, hidden: Set<String> = emptySet()) =
        CausalGraph(text.split(" ").map { it.take(1) to it.drop(1) }, hidden = hidden)

    /** 1,349 random questions answered by networkx 3.7 (separation) and pgmpy 1.1.2 (back-door sets). */
    @Test fun `equals the reference libraries on random diagrams`() {
        val rows = checkNotNull(javaClass.getResource("/metacog/graph_reference.txt")).readText().lines()
            .filter { it.isNotBlank() && !it.startsWith("#") }
        var backdoor = 0
        rows.forEach { row ->
            val (arrows, question, separated) = row.split("|")
            val valid = row.substringAfterLast("|")
            val (x, y, given) = question.split(" ")
            val set = given.split(",").filter { it != "-" }.toSet()
            val g = CausalGraph(arrows.split(" ").map { it.take(1) to it.drop(1) }, set + x + y)
            assertEquals(row, separated.toBoolean(), g.separated(setOf(x), setOf(y), set))
            if (valid != "-") { backdoor++; assertEquals(row, valid.toBoolean(), g.isBackdoorSet(x, y, set)) }
        }
        assertTrue(rows.size > 1300 && backdoor > 500)
    }

    @Test fun `a common cause must be held fixed and a common effect must not`() {
        assertEquals(listOf(setOf("Z")), graph("ZX ZY XY").backdoorSets("X", "Y"))
        assertEquals(listOf(emptySet<String>()), graph("XZ YZ XY").backdoorSets("X", "Y"))
        assertFalse(graph("XZ YZ XY").isBackdoorSet("X", "Y", setOf("Z")))
    }

    @Test fun `every smallest set is found and no larger one`() {
        assertEquals(listOf(setOf("A"), setOf("B")), graph("AX AB BY XY").backdoorSets("X", "Y"))
        assertEquals(listOf(setOf("A", "B")), graph("AX AY BX BY XY").backdoorSets("X", "Y"))
    }

    @Test fun `a hidden common cause leaves the front door`() {
        val g = graph("UX UY XM MY", setOf("U"))
        assertTrue(g.backdoorSets("X", "Y").isEmpty())
        assertEquals(listOf(setOf("M")), g.frontdoorSets("X", "Y"))
        assertTrue(graph("UX UY XM MY XY", setOf("U")).frontdoorSets("X", "Y").isEmpty())
        assertTrue(graph("UX UY UM XM MY", setOf("U")).frontdoorSets("X", "Y").isEmpty())
    }

    @Test fun `a circle and an unknown variable are refused`() {
        assertThrows(IllegalArgumentException::class.java) { graph("AB BC CA") }
        assertThrows(IllegalArgumentException::class.java) { graph("AB").separated(setOf("A"), setOf("Q"), emptySet()) }
    }
}
