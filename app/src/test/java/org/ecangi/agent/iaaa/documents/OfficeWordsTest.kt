package org.ecangi.agent.iaaa.documents

import org.junit.Assert.assertEquals
import org.junit.Test

class OfficeWordsTest {
    private val part = "<w:body><w:p><w:r><w:rPr><w:b/></w:rPr><w:t>Dear </w:t></w:r><w:r><w:t>Sa</w:t></w:r>" +
        "<w:proofErr w:type=\"x\"/><w:r><w:t xml:space=\"preserve\">mer &amp; co</w:t></w:r></w:p>" +
        "<w:tbl><w:tc><w:p><w:r><w:t>Samer</w:t></w:r></w:p></w:tc></w:tbl></w:body>"

    @Test fun aNameCutIntoPiecesIsFoundAndOnlyItsPiecesChange() {
        assertEquals(listOf("Dear Samer & co", "Samer"), OfficeWords.paragraphs(part))
        assertEquals(2, OfficeWords.count(part, "Samer"))
        val changed = OfficeWords.replace(part, "Samer & co", "Rita <R>")
        assertEquals(listOf("Dear Rita <R>", "Samer"), OfficeWords.paragraphs(changed))
        assertEquals(part.replace("<w:t>Sa</w:t>", "<w:t xml:space=\"preserve\">Rita &lt;R&gt;</w:t>")
            .replace("mer &amp; co", ""), changed)
    }

    @Test fun theSameWordTwiceInOnePiece() {
        val slide = "<a:p><a:r><a:t>2025 to 2025</a:t></a:r></a:p>"
        assertEquals("<a:p><a:r><a:t>2026 to 2026</a:t></a:r></a:p>", OfficeWords.replace(slide, "2025", "2026"))
        assertEquals(slide, OfficeWords.replace(slide, "1999", "1"))
        assertEquals("a\u00e9'", OfficeWords.plain("a&#xE9;&apos;"))
    }
}
