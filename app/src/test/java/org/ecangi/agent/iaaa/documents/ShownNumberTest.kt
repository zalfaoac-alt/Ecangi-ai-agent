package org.ecangi.agent.iaaa.documents

import org.junit.Assert.assertEquals
import org.junit.Test

class ShownNumberTest {
    @Test fun roundingNeverMakesNothingOutOfSomething() {
        fun shown(value: String, decimals: Int = 2) = ShownNumber.text(value.toBigDecimal(), decimals)
        assertEquals("0.00", shown("0"))
        assertEquals("2.50", shown("2.5")); assertEquals("0.50", shown("0.5")); assertEquals("12.35", shown("12.345"))
        assertEquals("0.00100", shown("0.001")); assertEquals("-0.0123", shown("-0.01234"))
        assertEquals("0.333", shown("0.33333333333333333333333333"))
        assertEquals("1×10^-40", shown("1e-40")); assertEquals("-1.23×10^308", shown("-1.2345e308"))
    }
}
