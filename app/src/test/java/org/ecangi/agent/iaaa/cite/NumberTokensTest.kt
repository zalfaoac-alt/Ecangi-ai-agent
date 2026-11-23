package org.ecangi.agent.iaaa.cite

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NumberTokensTest {
    @Test fun arabicIndicDigitsAndSeparatorsNormalize() {
        assertEquals(setOf("2.4", "2025"), NumberTokens.extract("٢٫٤ مليون في ٢٠٢٥"))
        assertEquals(setOf("433249"), NumberTokens.extract("٤٣٣٬٢٤٩"))
    }

    @Test fun groupingAndDecimalCommasCanonicalize() {
        assertEquals("433249", NumberTokens.canonical("433,249"))
        assertEquals("1234567.5", NumberTokens.canonical("1.234.567,5"))
        assertEquals("2.4", NumberTokens.canonical("2,4"))
        assertEquals("2.4", NumberTokens.canonical("2.40"))
        assertEquals("100", NumberTokens.canonical("100"))
    }

    @Test fun malformedTokenIsIgnored() {
        assertNull(NumberTokens.canonical("1.2.3"))
        assertEquals(emptySet<String>(), NumberTokens.extract("version 1.2.3"))
    }

    @Test fun listPrefixIsRemovedOnlyAtStart() {
        assertEquals("Beirut has 2 ports", NumberTokens.stripListPrefix("1. Beirut has 2 ports"))
        assertEquals("Item", NumberTokens.stripListPrefix("- Item"))
        assertEquals("Built in 1990.", NumberTokens.stripListPrefix("Built in 1990."))
    }
}
