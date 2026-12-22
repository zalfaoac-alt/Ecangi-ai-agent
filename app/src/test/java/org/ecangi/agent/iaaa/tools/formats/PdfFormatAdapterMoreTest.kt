package org.ecangi.agent.iaaa.tools.formats

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.RandomAccessFile

class PdfFormatAdapterMoreTest {
    @get:Rule val folder = TemporaryFolder()

    private fun reading(total: Int, visionStatus: String? = null, truncated: Boolean = false) =
        PdfFormatAdapter.Reading("text", total, listOf(1, 2), listOf(3), listOf(4), truncated, visionStatus)

    private fun failureOf(file: File): IllegalArgumentException? = runBlocking {
        try {
            PdfFormatAdapter().inspect(file, null)
            null
        } catch (e: IllegalArgumentException) {
            e
        }
    }

    @Test fun onlyPdfFilesAreSupportedWhateverTheCase() {
        val adapter = PdfFormatAdapter()
        assertTrue(adapter.supports(File("cv.pdf")))
        assertTrue(adapter.supports(File("CV.PDF")))
        assertFalse(adapter.supports(File("cv.docx")))
        assertFalse(adapter.supports(File("pdf")))
    }

    @Test fun coverageListsTextOcrAndUnreadPages() {
        val coverage = reading(4).coverage()
        assertEquals(4, coverage.getInt("total_pages"))
        assertEquals("[1,2]", coverage.getJSONArray("text_pages").toString())
        assertEquals("[3]", coverage.getJSONArray("ocr_pages").toString())
        assertEquals("[4]", coverage.getJSONArray("unread_pages").toString())
        assertFalse(coverage.getBoolean("text_truncated"))
        assertFalse(coverage.has("ocr_status"))
        assertFalse(coverage.has("unread_after_page"))
    }

    @Test fun coverageReportsTheVisionStatusAndTruncation() {
        val coverage = reading(4, visionStatus = "page_limit", truncated = true).coverage()
        assertEquals("page_limit", coverage.getString("ocr_status"))
        assertTrue(coverage.getBoolean("text_truncated"))
    }

    @Test fun aDocumentBeyondFiftyPagesSaysWhereReadingStopped() {
        assertEquals(50, reading(51).coverage().getInt("unread_after_page"))
        assertFalse(reading(50).coverage().has("unread_after_page"))
    }

    @Test fun theReadingNoteNamesTheLastPageRead() {
        assertEquals("", PdfFormatAdapter.partialNote(50, 50))
        val note = PdfFormatAdapter.partialNote(80, 50)
        assertTrue(note, note.contains("Only pages 1–50 of 80 were read"))
    }

    @Test fun aMissingFileIsRefusedByName() {
        val error = failureOf(File(folder.root, "absent.pdf"))
        assertEquals("file not found: absent.pdf", error?.message)
    }

    @Test fun aFileOverTwentyMegabytesIsRefusedBeforeReading() {
        val big = folder.newFile("big.pdf")
        RandomAccessFile(big, "rw").use { it.setLength(20L * 1024 * 1024 + 1) }
        val error = failureOf(big)
        if (error == null) fail("a file over the limit must be refused")
        assertTrue(error?.message, error?.message.orEmpty().startsWith("file too large (max 20MB)"))
    }
}
