package org.ecangi.agent.iaaa.metacog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class AgreementTest {
    @Test fun `equals the published reference implementation`() {
        val rows = checkNotNull(javaClass.getResource("/metacog/beta_reference.txt")).readText().lines()
            .filter { it.isNotBlank() && !it.startsWith("#") }.map { it.split(" ") }
        assertTrue(rows.size > 100)
        rows.forEach { (a, b, p) ->
            assertEquals("$a/$b", p.toDouble(), Agreement.confidence(a.toDouble(), b.toDouble()), 1e-8)
        }
    }

    /** For whole votes the rule is a binomial tail; the reference integrates numerically and is off by up to 2e-9. */
    @Test fun `equals exact arithmetic for whole votes`() {
        for (a in 1..40) for (b in 0 until a) {
            val n = a + b + 1
            var term = java.math.BigInteger.ONE
            var sum = term
            for (k in 1..a) { term = term * (n - k + 1).toBigInteger() / k.toBigInteger(); sum += term }
            val exact = sum.toBigDecimal().divide(java.math.BigInteger.TWO.pow(n).toBigDecimal()).toDouble()
            assertEquals("$a/$b", exact, Agreement.confidence(a.toDouble(), b.toDouble()), 1e-12)
        }
    }

    @Test fun `answers of one family are worth less than separate ones`() {
        assertEquals(4.0, Agreement.effectiveVotes(listOf(1, 1, 1, 1)), 1e-12)
        assertEquals(4 / 1.9, Agreement.effectiveVotes(listOf(4)), 1e-12)
        assertEquals(4.0, Agreement.effectiveVotes(listOf(4), 0.0), 1e-12)
        assertEquals(1.0, Agreement.effectiveVotes(listOf(50), 1.0), 1e-12)
    }

    @Test fun `one model can never reach certainty by repeating itself`() {
        val endless = Agreement.confidence(Agreement.effectiveVotes(listOf(1_000_000)), 0.0)
        assertTrue("$endless", endless < 0.96)
    }

    @Test fun `a tie is even and wrong input is refused`() {
        assertEquals(0.5, Agreement.confidence(3.0, 3.0), 0.0)
        assertThrows(IllegalArgumentException::class.java) { Agreement.confidence(1.0, 2.0) }
        assertThrows(IllegalArgumentException::class.java) { Agreement.effectiveVotes(listOf(1), 1.5) }
    }
}
