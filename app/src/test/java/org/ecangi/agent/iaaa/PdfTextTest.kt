package org.ecangi.agent.iaaa

import org.junit.Assert.assertEquals
import org.junit.Test

class PdfTextTest {
    @Test fun markdownBecomesTitledBlocks() {
        val b = PdfText.blocks("# Samer Haddad\n\n## Experience\n- **Import manager**, Cedar Freight\n---\nPlain line")
        assertEquals(listOf(
            PdfText.Block("Samer Haddad", PdfText.Style.TITLE),
            PdfText.Block("Experience", PdfText.Style.HEADING),
            PdfText.Block("• Import manager, Cedar Freight", PdfText.Style.BULLET),
            PdfText.Block("Plain line", PdfText.Style.BODY)), b)
    }
}
