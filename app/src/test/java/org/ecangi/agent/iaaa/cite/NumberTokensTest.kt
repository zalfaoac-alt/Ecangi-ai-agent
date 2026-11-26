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

    @Test fun spaceGroupedThousandsAreOneNumber() {
        assertEquals(setOf("519127", "2023"), NumberTokens.extract("519 127 habitants en 2023"))
        assertEquals(setOf("1721721"), NumberTokens.extract("1\u00A0721\u00A0721"))
        assertEquals(setOf("2017", "2023"), NumberTokens.extract("entre 2017 et 2023"))
    }

    @Test fun tableRankCellIsNotAFigure() {
        assertEquals("| Lando Norris | +0.639 |", NumberTokens.stripListPrefix("| 2 | Lando Norris | +0.639 |"))
        assertEquals("| 25 km2 | 266,000 |", NumberTokens.stripListPrefix("| 25 km2 | 266,000 |"))
    }

    @Test fun japaneseUnitsBecomePlainNumbers() {
        assertEquals(setOf("2026", "11", "1", "122430000", "530000", "0.43"),
            NumberTokens.extract("2026年11月1日現在の総人口（概算値）は1億2243万人で、53万人（0.43%）減少"))
        assertEquals(setOf("122598000"), NumberTokens.extract("総人口は1億2259万8千人"))
        assertEquals(setOf("14281897"), NumberTokens.extract("推計で14,281,897人"))
    }
}
