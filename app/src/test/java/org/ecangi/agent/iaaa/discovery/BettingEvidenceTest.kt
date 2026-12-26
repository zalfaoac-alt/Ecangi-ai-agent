package org.ecangi.agent.iaaa.discovery

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class BettingEvidenceTest {
    @Test fun `equals the capital of the published bets`() {
        val rows = checkNotNull(javaClass.getResource("/discovery/betting_reference.txt")).readText().lines()
            .filter { it.isNotBlank() && !it.startsWith("#") }.map { it.split("|") }
        assertEquals(40, rows.size)
        rows.forEach { (limit, values, capital) ->
            val test = BettingEvidence(limit.toDouble())
            values.split(",").forEach { test.add(it.toDouble()) }
            val expected = capital.toDouble()
            assertEquals(expected, test.capital, 1e-9 * (1 + expected))
        }
    }

    /** The guarantee itself: with no effect, capital 20 is ever reached in at most 5 % of the runs. */
    @Test fun `looking after every value does not create evidence`() {
        val runs = 4_000
        val reached = (0 until runs).count { seed ->
            val r = Random(seed)
            val test = BettingEvidence(0.5)
            (1..500).any { test.add(if (r.nextBoolean()) 1.0 else 0.0); test.capital >= 20 }
        }
        println("no effect: capital 20 reached in $reached of $runs runs")
        assertTrue(reached <= runs * 0.05)
    }

    @Test fun `a real effect is found and an opposite one never`() {
        val up = BettingEvidence(0.5)
        val down = BettingEvidence(0.5)
        val r = Random(1)
        repeat(400) {
            up.add(if (r.nextDouble() < 0.65) 1.0 else 0.0)
            down.add(if (r.nextDouble() < 0.35) 1.0 else 0.0)
        }
        assertTrue(up.capital > 1_000 && down.capital <= 1.5)
    }

    @Test fun `values outside the scale are refused`() {
        assertThrows(IllegalArgumentException::class.java) { BettingEvidence(0.5).add(1.01) }
        assertThrows(IllegalArgumentException::class.java) { BettingEvidence(0.5).add(Double.NaN) }
        assertThrows(IllegalArgumentException::class.java) { BettingEvidence(1.0) }
    }

    @Test fun `selection follows the published rule`() {
        val capital = mapOf("a" to 100.0, "b" to 45.0, "c" to 41.0, "d" to 1.0)
        assertEquals(setOf("a", "b", "c"), FalseDiscovery.select(capital, 0.05))
        val weak = mapOf("a" to 79.0, "b" to 1.0, "c" to 1.0, "d" to 1.0)
        assertEquals(emptySet<String>(), FalseDiscovery.select(weak, 0.05))
        assertEquals(emptySet<String>(), FalseDiscovery.select(emptyMap(), 0.05))
    }
}
