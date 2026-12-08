package org.ecangi.agent.iaaa.documents

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

/** Real Android-generated PDFs; no fake page counter or external OCR. */
@RunWith(AndroidJUnit4::class)
class C6PdfIntegrityAndroidTest {
    private fun request(text: String) = DocumentRequest.parse(
        JSONObject().put("format", "pdf").put("title", "Synthetic stock report")
            .put("content", JSONObject().put("blocks", JSONArray()
                .put(JSONObject().put("type", "paragraph").put("text", text))))
    )

    private fun withDirectory(block: (File) -> Unit) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val root = File(context.cacheDir, "c6-pdf-${UUID.randomUUID()}").apply { check(mkdirs()) }
        try { block(root) } finally { root.deleteRecursively() }
    }

    @Test fun genuinePdfWithSamePageCountButWrongQuantityIsRejected() = withDirectory { root ->
        val expected = request("Stock quantity: 17")
        val wrong = request("Stock quantity: 71")
        val control = File(root, "control.pdf")
        val actual = File(root, "wrong.pdf")
        val expectedPages = DocumentPdfWriter.write(control, expected) {}
        val actualPages = DocumentPdfWriter.write(actual, wrong) {}
        assertEquals(1, expectedPages)
        assertEquals(expectedPages, actualPages)
        assertEquals(actualPages, DocumentPdfWriter.pageCount(actual))
        val files = DocumentFiles(File(root, "output"), { file, _, active ->
            DocumentPdfWriter.write(file, wrong, active)
        }, DocumentPdfWriter::pageCount)
        assertThrows(IllegalArgumentException::class.java) { files.create(expected) }
        assertTrue(File(root, "output/created").listFiles().orEmpty().isEmpty())
    }

    @Test fun genuinePdfMissingParagraphButSamePageCountIsRejected() = withDirectory { root ->
        val expected = request("First paragraph\nRequired second paragraph")
        val wrong = request("First paragraph")
        val control = File(root, "control.pdf")
        val actual = File(root, "wrong.pdf")
        assertEquals(DocumentPdfWriter.write(control, expected) {},
            DocumentPdfWriter.write(actual, wrong) {})
        val files = DocumentFiles(File(root, "output"), { file, _, active ->
            DocumentPdfWriter.write(file, wrong, active)
        }, DocumentPdfWriter::pageCount)
        assertThrows(IllegalArgumentException::class.java) { files.create(expected) }
        assertTrue(File(root, "output/created").listFiles().orEmpty().isEmpty())
    }

    @Test fun correctMixedLanguageMultiPagePdfStillPublishes() = withDirectory { root ->
        val text = (1..160).joinToString("\n") { "سطر $it — Inventory line $it" }
        val files = DocumentFiles(root, DocumentPdfWriter::write, DocumentPdfWriter::pageCount)
        val receipt = files.create(request(text))
        val actual = File(root, receipt.file)
        assertTrue(actual.isFile)
        assertTrue(DocumentPdfWriter.pageCount(actual) > 1)
        assertEquals(actual.length(), receipt.bytes)
    }
}
