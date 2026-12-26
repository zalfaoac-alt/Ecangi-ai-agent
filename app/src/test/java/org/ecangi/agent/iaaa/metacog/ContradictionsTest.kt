package org.ecangi.agent.iaaa.metacog

import org.ecangi.agent.iaaa.metacog.Content.Fact
import org.ecangi.agent.iaaa.metacog.Content.Order
import org.ecangi.agent.iaaa.metacog.Content.Quantity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ContradictionsTest {
    @Test fun `ranges that cannot meet contradict and ranges that touch do not`() {
        val all = listOf(Quantity("a", "rent", "USD", 500.0, 600.0), Quantity("b", "rent", "USD", 700.0, 700.0),
            Quantity("c", "rent", "USD", 600.0, 700.0))
        assertEquals(setOf(setOf("a", "b")), Contradictions.find(all))
    }

    @Test fun `different units or subjects are never compared`() {
        val all = listOf(Quantity("a", "rent", "USD", 1.0, 1.0), Quantity("b", "rent", "EUR", 2.0, 2.0),
            Quantity("c", "fee", "USD", 3.0, 3.0))
        assertTrue(Contradictions.find(all).isEmpty())
    }

    @Test fun `yes and no about one thing contradict`() {
        assertEquals(setOf(setOf("a", "b")),
            Contradictions.find(listOf(Fact("a", "open", true), Fact("b", "open", false), Fact("c", "open", true)))
                .filter { "a" in it }.toSet())
    }

    @Test fun `a circle of before is impossible and only the circle is blamed`() {
        val steps = listOf(Order("1", "time", "x", "y"), Order("2", "time", "y", "z"), Order("3", "time", "z", "x"),
            Order("4", "time", "z", "w"), Order("5", "size", "w", "x"))
        assertEquals(setOf(setOf("1", "2", "3")), Contradictions.find(steps))
        assertEquals(setOf(setOf("s")), Contradictions.find(listOf(Order("s", "time", "x", "x"))))
    }

    @Test fun `a found contradiction reaches the conclusions`() {
        val l = BeliefLedger()
        l.assume("guess", "Rent is 500"); l.observe("contract", "Rent is 700", "contract.pdf")
        l.infer("budget", "500 is enough", setOf("guess"))
        Contradictions.record(l, listOf(Quantity("guess", "rent", "USD", 500.0, 500.0),
            Quantity("contract", "rent", "USD", 700.0, 700.0)))
        assertEquals(Standing.DISPUTED, l.judge("budget").standing)
    }

    @Test fun `an invalid range is refused`() {
        assertThrows(IllegalArgumentException::class.java) { Quantity("a", "x", "m", 2.0, 1.0) }
        assertThrows(IllegalArgumentException::class.java) { Quantity("a", "x", "m", Double.NaN, 1.0) }
    }
}
