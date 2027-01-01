package org.ecangi.agent.cleanv2

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.IOException

class FilePageTest {
    @Test fun aSheetAndADocumentAreSearchedByTheirWords() {
        assertEquals("a | b\nc", FilePage.Grid("s", listOf(listOf("a", "b"), listOf("c"))).text)
        val table = WordBlock.Table(listOf(listOf("x", "y")))
        assertEquals("عنوان\nx | y", FilePage.Document(listOf(WordBlock.Heading(1, "عنوان"), table)).text)
    }

    @Test fun eachReasonIsItsOwn() {
        assertEquals(ViewProblem.LOCKED, ViewProblem.of(SecurityException()))
        assertEquals(ViewProblem.TOO_LARGE, ViewProblem.of(IllegalStateException("entry too large")))
        assertEquals(ViewProblem.TOO_LARGE, ViewProblem.of(OutOfMemoryError()))
        assertEquals(ViewProblem.RESTART, ViewProblem.of(org.ecangi.agent.iaaa.documents.PhonePdf.Spent()))
        assertEquals(ViewProblem.DAMAGED, ViewProblem.of(IOException("bad zip")))
        assertEquals(ViewProblem.entries.size, ViewProblem.entries.map { it.words() }.distinct().size)
    }
}
