package org.ecangi.agent.iaaa.tools.formats

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PdfFormatAdapterTest {
    @Test fun aShortPdfGetsNoNote() {
        assertEquals("", PdfFormatAdapter.partialNote(50, 50))
        assertEquals("", PdfFormatAdapter.partialNote(3, 50))
    }

    @Test fun aLongPdfSaysItWasReadInPart() {
        val note = PdfFormatAdapter.partialNote(120, 50)
        assertTrue(note.contains("1–50 of 120"))
        assertTrue(note.contains("not read"))
    }
}
