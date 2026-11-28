package org.ecangi.agent.iaaa.documents

import org.ecangi.agent.iaaa.documents.DocumentRequestTest.Companion.parseBlocks
import org.junit.Assert.*
import org.junit.Test

class DocumentPdfWriterTest {
    @Test fun laysOutAllBlocksInOrderBeforeRendering() {
        val request = parseBlocks("pdf")
        val lines = DocumentPdfWriter.paragraphs(request)
        assertEquals(request.title, lines.first().text)
        assertTrue(lines.first().bold)
        assertTrue(lines.any { it.text.startsWith("• باب") })
        assertTrue(lines.any { it.text == "ليمون   |   4" })
    }
}
