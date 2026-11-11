package org.ecangi.agent

import org.junit.Assert.assertEquals
import org.junit.Test

/** INTENTIONAL NEGATIVE TEST: retain until CI rejection is verified. */
class SovereignNegativeTest {
    private fun add(a: Int, b: Int): Int = a - b

    @Test
    fun additionMustBeCorrect() {
        assertEquals("SOVEREIGN GATE: Intentional defect detected", 15, add(10, 5))
    }
}
