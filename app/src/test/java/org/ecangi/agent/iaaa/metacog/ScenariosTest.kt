package org.ecangi.agent.iaaa.metacog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class ScenariosTest {
    private val shop = ScenarioModel(mapOf("price" to Equation(10.0), "ads" to Equation(0.0),
        "sales" to Equation(200.0, mapOf("price" to -10.0, "ads" to 0.5)),
        "profit" to Equation(0.0, mapOf("sales" to 4.0, "ads" to -1.0))))

    @Test fun `a decision replaces the usual cause and flows on`() {
        val expected = mapOf("price" to 12.0, "ads" to 0.0, "sales" to 80.0, "profit" to 320.0)
        assertEquals(expected, shop.values(mapOf("price" to 12.0)))
    }

    @Test fun `what would have been keeps what was particular about the real case`() {
        val real = mapOf("price" to 10.0, "ads" to 0.0, "sales" to 130.0, "profit" to 500.0)
        val other = shop.wouldHaveBeen(real, mapOf("price" to 12.0))
        assertEquals(110.0, other.getValue("sales"), 1e-9)
        assertEquals(420.0, other.getValue("profit"), 1e-9)
        assertEquals(real, shop.wouldHaveBeen(real, emptyMap()))
    }

    @Test fun `a real case with a missing value is refused instead of filled in`() {
        assertThrows(IllegalArgumentException::class.java) { shop.wouldHaveBeen(mapOf("price" to 1.0), emptyMap()) }
    }

    @Test fun `ranks scenarios and finds the weight that would change the choice`() {
        val options = mapOf("cheap" to mapOf("price" to 8.0), "ads" to mapOf("ads" to 20.0), "same" to emptyMap())
        val c = shop.compare("profit", options)
        assertEquals(listOf("cheap", "ads", "same"), c.ranked.map { it.name })
        val p = c.tippingPoints.first { it.cause == "ads" && it.effect == "sales" }
        assertEquals(1.25, p.flipsAt, 1e-9)
    }

    @Test fun `at every tipping point the two best are equal, on random models`() {
        repeat(200) { seed ->
            val r = Random(seed)
            val names = listOf("a", "b", "c", "d", "e")
            val eq = names.withIndex().associate { (i, n) ->
                val causes = names.take(i).filter { r.nextInt(3) > 0 }
                n to Equation(r.nextDouble(-3.0, 3.0), causes.associateWith { r.nextDouble(-2.0, 2.0) })
            }
            val s = mapOf("one" to mapOf("a" to 1.0), "two" to mapOf("b" to -1.0))
            ScenarioModel(eq).compare("e", s).tippingPoints.forEach { t ->
                val e = eq.getValue(t.effect)
                val m = ScenarioModel(eq + (t.effect to e.copy(weights = e.weights + (t.cause to t.flipsAt))))
                val (x, y) = s.values.map { m.values(it).getValue("e") }
                assertEquals("seed $seed $t", x, y, 1e-6 * (1 + kotlin.math.abs(x) + kotlin.math.abs(t.flipsAt)))
            }
        }
    }

    @Test fun `circles, missing equations and unknown decisions are refused`() {
        assertThrows(IllegalArgumentException::class.java) {
            ScenarioModel(mapOf("a" to Equation(0.0, mapOf("b" to 1.0)), "b" to Equation(0.0, mapOf("a" to 1.0))))
        }
        assertThrows(IllegalArgumentException::class.java) {
            ScenarioModel(mapOf("a" to Equation(0.0, mapOf("b" to 1.0))))
        }
        assertThrows(IllegalArgumentException::class.java) { shop.values(mapOf("weather" to 1.0)) }
        assertTrue(shop.compare("profit", mapOf("only" to emptyMap())).tippingPoints.isEmpty())
    }
}
