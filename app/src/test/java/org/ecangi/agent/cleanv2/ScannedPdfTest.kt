package org.ecangi.agent.cleanv2

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class ScannedPdfTest {
    private class FakePages(override val count: Int) : PdfPages {
        val rendered = mutableListOf<Pair<Int, Int>>()
        var closed = false
        override fun renderJpeg(index: Int, maxPx: Int): ByteArray {
            rendered += index to maxPx
            return byteArrayOf(index.toByte())
        }
        override fun close() { closed = true }
    }

    @Test fun rendersAtMostFivePagesAt1600Px() {
        val fake = FakePages(12)
        val pages = ScannedPdf.read { fake }
        assertEquals(listOf(0, 1, 2, 3, 4), fake.rendered.map { it.first })
        assertTrue(fake.rendered.all { it.second == 1600 })
        assertEquals(12, pages.total)
        assertEquals("read pages 1-5 of 12", pages.coverage)
        assertTrue(fake.closed)
    }

    @Test fun shortDocumentIsReadWhole() {
        assertEquals("read pages 1-2 of 2", ScannedPdf.read { FakePages(2) }.coverage)
    }

    @Test fun unreadableDocumentsAreReportedNotAnalysed() {
        fun reason(open: () -> PdfPages) = try { ScannedPdf.read(open);
            null } catch (e: DocumentUnreadable) { e.reason }
        assertEquals(DocumentUnreadable.Reason.ENCRYPTED, reason { throw SecurityException("password") })
        assertEquals(DocumentUnreadable.Reason.CORRUPT, reason { throw IOException("not a pdf") })
        assertEquals(DocumentUnreadable.Reason.EMPTY, reason { FakePages(0) })
    }

    @Test fun promptStatesCoverageAndForbidsUnrequestedSearch() {
        val prompt = ScannedPdf.prompt("اقرأ الملف", "scan.pdf", "read pages 1-5 of 12", "Invoice total 300")
        assertTrue(prompt.startsWith("User question: اقرأ الملف\n"))
        assertTrue(prompt.contains("read pages 1-5 of 12"))
        assertTrue(prompt.contains("do not search the web unless the owner asks"))
        assertTrue(prompt.contains("Invoice total 300"))
    }
}
