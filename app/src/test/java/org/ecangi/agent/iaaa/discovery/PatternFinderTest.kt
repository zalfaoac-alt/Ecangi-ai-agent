package org.ecangi.agent.iaaa.discovery

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class PatternFinderTest {
    @Test fun `equals the reference package`() {
        val rows = checkNotNull(javaClass.getResource("/discovery/dcor_reference.txt")).readText().lines()
            .filter { it.isNotBlank() && !it.startsWith("#") }.map { it.split("|") }
        assertEquals(30, rows.size)
        fun numbers(s: String) = s.split(",").map { it.toDouble() }
        rows.forEach { (x, y, d) ->
            assertEquals(d.toDouble(), PatternFinder.distanceCorrelation(numbers(x), numbers(y)), 1e-9)
        }
    }

    private fun data(seed: Int, rows: Int = 200): Map<String, List<Double>> {
        val r = Random(seed)
        fun noise(size: Double) = (r.nextDouble() - 0.5) * size
        val x = List(rows) { r.nextDouble(-1.0, 1.0) }
        return mapOf("x" to x, "square" to x.map { it * it + noise(0.4) }, "u" to List(rows) { noise(1.0) },
            "v" to List(rows) { noise(1.0) }, "w" to List(rows) { noise(1.0) })
    }

    @Test fun `finds a curved relation that a straight-line correlation misses`() {
        val d = data(3)
        val report = PatternFinder().find(d, 1)
        assertEquals(listOf("x" to "square"), report.confirmed.map { it.first to it.second })
        assertEquals(10, report.pairsLookedAt)
    }

    @Test fun `unrelated data rarely give a confirmed relation`() {
        val runs = 200
        val wrong = (0 until runs).count { seed ->
            PatternFinder().find((data(seed, 60) - "square"), seed.toLong()).confirmed.isNotEmpty()
        }
        println("no relation: something confirmed in $wrong of $runs runs")
        assertTrue(wrong <= 18)
    }

    @Test fun `incomplete or too few data are refused`() {
        assertThrows(IllegalArgumentException::class.java) { PatternFinder().find(emptyMap(), 1) }
        assertThrows(IllegalArgumentException::class.java) {
            PatternFinder().find(mapOf("a" to List(30) { 1.0 }, "b" to List(29) { 1.0 }), 1)
        }
        assertThrows(IllegalArgumentException::class.java) {
            PatternFinder().find(mapOf("a" to List(30) { Double.NaN }), 1)
        }
        assertEquals(0.0, PatternFinder.distanceCorrelation(List(5) { 1.0 }, List(5) { it.toDouble() }), 0.0)
    }

    @Test fun `extreme or constant values confirm nothing by overflow`() {
        val extreme = List(60) { if (it % 2 == 0) 1e308 else -1e308 }
        val constant = PatternFinder().find(mapOf("a" to extreme, "b" to List(60) { 3.0 }), 1)
        assertTrue(constant.confirmed.isEmpty())
        val small = extreme.map { it / 1e308 }
        val other = List(60) { (it % 7).toDouble() }
        val expected = PatternFinder.distanceCorrelation(small, other)
        assertEquals(expected, PatternFinder.distanceCorrelation(extreme, other), 1e-12)
    }
}
