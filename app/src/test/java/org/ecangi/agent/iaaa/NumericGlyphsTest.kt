package org.ecangi.agent.iaaa

import org.junit.Assert.assertEquals
import org.junit.Test

class NumericGlyphsTest {
    @Test fun allThreeDecimalDigitFormsPreserveOffsetsAndUnrelatedText() {
        val input = "A: ٠١٢٣٤٥٦٧٨٩ / ۰۱۲۳۴۵۶۷۸۹ / 0123456789 — ٢٥٫٥٪"
        val expected = "A: 0123456789 / 0123456789 / 0123456789 — 25.5%"
        val mapped = NumericGlyphs.matching(input)
        assertEquals(expected, mapped)
        assertEquals(input.length, mapped.length)
        assertEquals("25٫5٪", NumericGlyphs.digits("٢٥٫٥٪"))
        assertEquals("1,234", NumericGlyphs.matching("١٬٢٣٤"))
    }
}
