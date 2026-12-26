package org.ecangi.agent.cleanv2

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FilePagesTest {
    @Test fun slidesAndSheetsKeepTheirOwnPage() {
        assertEquals(listOf("Slide 1:\nA", "Slide 2:\nB"), FilePages.pieces("Slide 1:\nA\n\nSlide 2:\nB"))
        assertEquals(2, FilePages.pieces("Sheet: مبيعات\n1 | 2\n\nSheet: كلفة\n3").size)
    }

    @Test fun aLongTextIsCutAtLineEndsAndNothingIsLost() {
        val lines = (1..400).map { "سطر رقم $it من نص طويل" }
        val pages = FilePages.pieces(lines.joinToString("\n"))
        assertTrue(pages.size > 2 && pages.all { it.length <= 3100 })
        assertEquals(lines, pages.flatMap { it.lines() })
        assertEquals(listOf(""), FilePages.pieces(""))
    }

    @Test fun searchFindsThePagesWhateverTheArabicMarks() {
        val pages = listOf("مقدمة", "الفاتورةُ الأولى", "Total", "فاتوره ثانية")
        assertEquals(listOf(1, 3), FilePages.found(pages, "فاتورة"))
        assertEquals(listOf(2), FilePages.found(pages, "TOTAL"))
        assertEquals(emptyList<Int>(), FilePages.found(pages, " "))
    }

    @Test fun onlyKindsEagleCanReadAreShownHere() {
        listOf("a.pdf", "b.DOCX", "c.xlsx", "d.pptx", "e.md", "f.csv").forEach { assertTrue(it, FilePages.canShow(it)) }
        listOf("a.zip", "b.mp3", "c").forEach { assertFalse(it, FilePages.canShow(it)) }
    }
}
