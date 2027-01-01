package org.ecangi.agent.iaaa.tools.formats

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BidiVisualTest {
    @Test fun anArabicLineLeftToRightOnThePageReadsRightToLeft() {
        // Page order (left to right): الجديد بالعالم مرحبا
        assertEquals("مرحبا بالعالم الجديد", BidiVisual.line(listOf("الجديد", "بالعالم", "مرحبا")))
    }

    @Test fun lettersOfAnArabicWordAreReversedByGlyphSoALigatureKeepsItsTwoLetters() {
        // "ملاحظاتي" drawn left to right: ي ت ا ظ ح (لا) م, where the lam-alef glyph carries both letters.
        assertEquals("ملاحظاتي", BidiVisual.word(listOf("ي", "ت", "ا", "ظ", "ح", "لا", "م")))
        assertEquals("ملاحظاتي", BidiVisual.word(listOf("ي", "ت", "ا", "ظ", "ح", "\uFEFB", "م")))
    }

    @Test fun latinWordsAndNumbersKeepTheirOrderAndSitWhereTheyReadInAnArabicLine() {
        // Reads: رقم الفاتورة Invoice 123 (the Latin run keeps its own order) -> page order: Invoice 123 الفاتورة رقم
        assertEquals("رقم الفاتورة Invoice 123", BidiVisual.line(listOf("Invoice", "123", "الفاتورة", "رقم")))
        assertEquals("رقم 123", BidiVisual.line(listOf("123", "رقم")))
    }

    @Test fun aLatinLineIsUntouchedAndAnArabicWordInsideItKeepsItsPlace() {
        assertEquals("Invoice number 123", BidiVisual.line(listOf("Invoice", "number", "123")))
        assertEquals("Hello مرحبا world", BidiVisual.line(listOf("Hello", "مرحبا", "world")))
        assertEquals("Invoice", BidiVisual.word(listOf("I", "n", "v", "o", "i", "c", "e")))
    }

    @Test fun directionAndPresentationFormsAreDetected() {
        assertTrue(BidiVisual.isRtl("مرحبا"))
        assertFalse(BidiVisual.isRtl("hello 123"))
        assertEquals("لا", BidiVisual.plain("\uFEFB"))
        assertEquals("abc", BidiVisual.plain("abc"))
    }
}
