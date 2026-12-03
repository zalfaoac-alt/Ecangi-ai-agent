package org.ecangi.agent.e2e

import android.graphics.BitmapFactory
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import androidx.core.content.FileProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.ecangi.agent.cleanv2.AndroidPdfPages
import org.ecangi.agent.iaaa.documents.DocumentsModule
import org.ecangi.agent.iaaa.documents.DocumentPdfWriter
import org.ecangi.agent.iaaa.documents.DocumentRequest
import org.ecangi.agent.iaaa.documents.DocumentChecks
import org.ecangi.agent.iaaa.governance.ActionGate
import org.ecangi.agent.iaaa.phone.PhoneIntents
import org.ecangi.agent.iaaa.tools.PdfOcrRequest
import org.ecangi.agent.iaaa.tools.ReadDocumentNativeTool
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class DocumentsAndroidTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
    private val documents get() = File(app.filesDir, "documents").apply { mkdirs() }

    @Test fun createsAndReopensSevenFormatsAndOnlySharesAuthoredFiles() = runBlocking<Unit> {
        val tool = ActionGate.guard(DocumentsModule(app).tools.single())
        val title = "EAGLE-T3-${UUID.randomUUID()}"
        val table = JSONObject("""{"header":["Name","Count"],"rows":[["قلم & <\"",5]]}""")
        val blocks = JSONObject("""{"blocks":[{"type":"paragraph","text":"مرحبا بالعالم\nLatin text < & \""}]}""")
        val created = mutableListOf<File>()
        try {
            for (format in listOf("csv", "json", "md", "html", "docx", "xlsx", "pdf")) {
                val args = JSONObject().put("format", format).put("title", title)
                    .put("content", if (format in setOf("csv", "xlsx")) table else blocks)
                val receipt = JSONObject(withContext(PhoneIntents.Owner("Create a $format document")) { tool.execute(args) })
                // Test fixture only: expose the independently decoded text if the mixed-script PDF fails.
                if (format == "pdf" && !receipt.getBoolean("saved")) {
                    val fixture = File.createTempFile("phase3-evidence-", ".pdf", app.cacheDir)
                    try {
                        DocumentPdfWriter.write(fixture, DocumentRequest.parse(args)) {}
                        val seen = DocumentPdfWriter.readText(app, fixture)
                        fail("Synthetic PDF fixture text " + org.json.JSONArray(seen) + "; " + receipt)
                    } finally { fixture.delete() }
                }
                assertTrue(receipt.toString(), receipt.getBoolean("saved"))
                assertTrue(receipt.toString(), receipt.getBoolean("verified"))
                assertTrue(receipt.toString(), receipt.getBoolean("structural_verified"))
                assertTrue(receipt.toString(), receipt.getBoolean("content_verified"))
                assertTrue(receipt.toString(), receipt.getJSONArray("content_checks").length() > 0)
                val file = File(documents, receipt.getString("file")).also { created += it }
                val uri = FileProvider.getUriForFile(app, app.packageName + ".files", file)
                app.contentResolver.openInputStream(uri)!!.use { input ->
                    assertEquals(receipt.getLong("bytes"), input.readBytes().size.toLong())
                }
            }
            assertThrows(IllegalArgumentException::class.java) {
                FileProvider.getUriForFile(app, app.packageName + ".files", File(documents, "private.pdf"))
            }
        } finally {
            created.forEach { it.delete() }
        }
    }

    @Test fun localTextAndExplicitOcrInAMixedPdfReportDifferentPageNumbers() = runBlocking {
        PDFBoxResourceLoader.init(app)
        val file = File.createTempFile("mixed-", ".pdf", documents)
        try {
            val pdf = PdfDocument()
            try {
                val paint = Paint().apply { textSize = 40f }
                val textPage = pdf.startPage(PdfDocument.PageInfo.Builder(600, 800, 1).create())
                textPage.canvas.drawText("Selectable tree", 30f, 80f, paint)
                pdf.finishPage(textPage)
                val scanned = pdf.startPage(PdfDocument.PageInfo.Builder(2100, 3000, 2).create())
                scanned.canvas.drawCircle(60f, 100f, 20f, paint)
                pdf.finishPage(scanned)
                file.outputStream().use(pdf::writeTo)
            } finally {
                pdf.close()
            }
            val sent = mutableListOf<Int>()
            val tool = ReadDocumentNativeTool(documents, selectedAttachment = file.name) { pdf, page ->
                sent += page
                val jpeg = AndroidPdfPages(pdf).use { it.renderJpeg(page - 1, 2048) }
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, bounds)
                assertTrue(maxOf(bounds.outWidth, bounds.outHeight) in 1..2048)
                "Observed scan content"
            }
            val args = JSONObject().put("filename", file.name)
            val denied = withContext(PdfOcrRequest.Budget() + PhoneIntents.Owner("What is a PDF?")) {
                JSONObject(tool.execute(args))
            }
            assertEquals("ok", denied.getString("status"))
            assertTrue(sent.isEmpty())
            assertEquals("[2]", denied.getJSONObject("coverage").getJSONArray("unread_pages").toString())
            val allowed = withContext(PdfOcrRequest.Budget() + PhoneIntents.Owner("Read this PDF")) {
                JSONObject(tool.execute(args))
            }
            assertEquals(listOf(2), sent)
            assertTrue(allowed.getString("text").contains("Selectable tree"))
            assertTrue(allowed.getString("text").contains("Observed scan content"))
            val coverage = allowed.getJSONObject("coverage")
            assertEquals("[1]", coverage.getJSONArray("text_pages").toString())
            assertEquals("[2]", coverage.getJSONArray("ocr_pages").toString())
            assertEquals("[]", coverage.getJSONArray("unread_pages").toString())
        } finally {
            file.delete()
        }
    }
    @Test fun aMultiPagePdfDoesNotRepeatOffPageContent() = runBlocking<Unit> {
        val paragraphs = (1..140).joinToString("\n") { "Receipt line $it final value ${it * 5}" }
        val args = JSONObject().put("format", "pdf").put("title", "Phase 3 receipt " + UUID.randomUUID())
            .put("content", JSONObject().put("blocks", org.json.JSONArray().put(JSONObject()
                .put("type", "paragraph").put("text", paragraphs))))
        val receipt = JSONObject(withContext(PhoneIntents.Owner("Create a PDF document")) {
            ActionGate.guard(DocumentsModule(app).tools.single()).execute(args)
        })
        assertTrue(receipt.toString(), receipt.getBoolean("saved"))
        assertTrue(receipt.toString(), receipt.getBoolean("content_verified"))
        val file = File(documents, receipt.getString("file"))
        try { assertTrue(DocumentPdfWriter.pageCount(file) >= 2) } finally { file.delete() }
    }

    @Test fun androidOcrDisclosesClippingAndResumesOnASeparateTurn() = runBlocking {
        PDFBoxResourceLoader.init(app)
        val file = File.createTempFile("scan-resume-", ".pdf", documents)
        try {
            val pdf = PdfDocument()
            try {
                val paint = Paint()
                repeat(12) { i ->
                    val page = pdf.startPage(PdfDocument.PageInfo.Builder(400, 500, i + 1).create())
                    page.canvas.drawCircle(40f, 40f, 20f, paint)
                    pdf.finishPage(page)
                }
                file.outputStream().use(pdf::writeTo)
            } finally { pdf.close() }
            val seen = mutableListOf<Int>()
            val tool = ReadDocumentNativeTool(documents, selectedAttachment = file.name) { _, page ->
                seen += page
                if (page == 1) "x".repeat(15_999) + "😀tail" else "Scanned page $page"
            }
            suspend fun read(start: Int, budget: PdfOcrRequest.Budget): JSONObject =
                withContext(budget + PhoneIntents.Owner("Read this PDF from page $start")) {
                    val args = JSONObject().put("filename", file.name).put("start_page", start)
                    JSONObject(tool.execute(args))
                }
            val budget = PdfOcrRequest.Budget()
            val first = read(1, budget)
            val c = first.getJSONObject("coverage")
            assertFalse(c.getBoolean("complete_document"))
            assertTrue(c.getBoolean("text_truncated"))
            assertEquals("[1]", c.getJSONArray("ocr_truncated_pages").toString())
            assertFalse(first.getString("text").contains("tail"))
            assertFalse(first.getString("text").any { it.isSurrogate() })
            assertEquals("[11,12]", c.getJSONArray("unread_pages").toString())
            assertTrue(c.getBoolean("next_page_requires_new_turn"))
            assertEquals(11, c.getInt("next_page"))
            assertEquals((1..10).toList(), seen)

            val inSameTurn = read(11, budget).getJSONObject("coverage")
            assertTrue(inSameTurn.getBoolean("next_page_requires_new_turn"))
            assertEquals((1..10).toList(), seen)
            val later = read(11, PdfOcrRequest.Budget())
            assertEquals((1..12).toList(), seen)
            assertEquals("[11,12]", later.getJSONObject("coverage").getJSONArray("ocr_pages").toString())
            assertTrue(later.getString("text").contains("Scanned page 12"))
            assertFalse(later.getJSONObject("coverage").getBoolean("complete_document"))
        } finally { file.delete() }
        Unit
    }

    @Test fun androidPdfVerificationRejectsDifferentUnitsInRealFiles() {
        val intended = DocumentRequest.parse(JSONObject("""{"format":"pdf","title":"Measurements","content":
            {"blocks":[{"type":"paragraph","text":"Area: 12 m²"}]}}"""))
        val changed = DocumentRequest.parse(JSONObject("""{"format":"pdf","title":"Measurements","content":
            {"blocks":[{"type":"paragraph","text":"Area: 12 m2"}]}}"""))
        val file = File.createTempFile("units-", ".pdf", app.cacheDir)
        try {
            val pages = DocumentPdfWriter.write(file, intended) {}
            assertTrue(DocumentChecks.verify(intended, file, pages, { DocumentPdfWriter.readText(app, it) },
                DocumentPdfWriter::pageCount).contentVerified)
            val changedPages = DocumentPdfWriter.write(file, changed) {}
            assertThrows(IllegalArgumentException::class.java) {
                DocumentChecks.verify(intended, file, changedPages, { DocumentPdfWriter.readText(app, it) },
                    DocumentPdfWriter::pageCount)
            }
        } finally { file.delete() }
    }
}
