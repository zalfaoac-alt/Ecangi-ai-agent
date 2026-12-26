package org.ecangi.agent.iaaa.documents

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class PdfWordsTest {
    @Test fun theNumberOfWordsReadAgainIsTheRealOne() {
        val request = DocumentRequestTest.parseBlocks("pdf")
        val all = PdfPiece.of(request).joinToString(" ") { it.toString() }
        val whole = PdfWords.check(request, all)
        val asked = whole.substringAfterLast(' ').toInt()
        assertEquals("PDF words read again: $asked of $asked", whole)
        assertEquals("PDF words read again: 1 of $asked", PdfWords.check(request, "ليمون"))
        assertEquals("", PdfWords.read(File("gone.pdf")))
    }
}
