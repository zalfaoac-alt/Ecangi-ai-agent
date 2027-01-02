package org.ecangi.agent.iaaa.cite

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NumberMatchTest {
    private fun m(shown: String, sentence: String, vararg quoted: String, min: Int = 2) =
        NumberMatch.match(shown, sentence, quoted.toSet(), min)

    @Test fun exactNumber() = assertEquals(NumberMatch.Kind.EXACT, m("2.4", "x", "2.4"))

    @Test fun roundedWithScaleWord() {
        assertEquals(NumberMatch.Kind.ROUNDED, m("5.9", "about 5.9 million people", "5897467"))
        assertEquals(NumberMatch.Kind.ROUNDED, m("5.9", "نحو 5.9 مليون نسمة", "5897467"))
        assertEquals(NumberMatch.Kind.ROUNDED, m("5", "about 5 million", "4920100"))
    }

    @Test fun scaleNeedsItsWord() = assertNull(m("5.9", "5.9 people", "5897467"))

    @Test fun roundedDecimal() = assertEquals(NumberMatch.Kind.ROUNDED, m("1.1", "1.1 dollars", "1.0982"))

    @Test fun wrongFigureStaysUnmatched() {
        assertNull(m("3.5", "3.5 million", "2.4", "2025"))
        assertNull(m("4.8", "it doubled to 4.8 million", "2.4", "2025", min = 3))
    }

    @Test fun calculatedRatioDifferenceAndPercentage() {
        assertEquals(NumberMatch.Kind.CALCULATED, m("4.3", "4.3 times denser", "568", "133"))
        assertEquals(NumberMatch.Kind.CALCULATED, m("1201", "larger by 1,201 km2", "10452", "9251", min = 3))
        assertEquals(NumberMatch.Kind.CALCULATED, m("88.5", "88.5% of the area", "10452", "9251", min = 3))
    }

    @Test fun shortNumbersAreNeverCalculations() {
        assertNull(m("4", "4 times", "568", "133"))
        assertNull(m("4.3", "4.3 times", "568", "133", min = 3))
    }

    @Test fun yearsAreNeitherOperandsNorResults() {
        assertNull(m("2025", "in 2025", "2024", "1"))
        assertNull(m("2022.6", "x", "2025", "2.4"))
    }

    @Test fun contextFigures() {
        assertTrue(NumberMatch.isContextFigure("2026"))
        assertTrue(NumberMatch.isContextFigure("29031.7"))
        assertFalse(NumberMatch.isContextFigure("8"))
        assertFalse(NumberMatch.isContextFigure("15"))
    }

    @Test fun dateDaysAreRecognised() {
        assertEquals(setOf("16"), NumberMatch.dateDays("raised at the 16 September 2026 meeting"))
        assertEquals(setOf("26"), NumberMatch.dateDays("اليوم (26 نوفمبر 2026)"))
        assertEquals(setOf("1"), NumberMatch.dateDays("prévue le 1er décembre"))
        assertEquals(emptySet<String>(), NumberMatch.dateDays("8 candidates in 2026"))
    }
}
