package org.ecangi.agent.e2e

import android.graphics.BitmapFactory
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import androidx.core.content.FileProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.ecangi.agent.cleanv2.AndroidPdfPages
import org.ecangi.agent.iaaa.documents.DocumentsModule
import org.ecangi.agent.iaaa.governance.ActionGate
import org.ecangi.agent.iaaa.phone.PhoneIntents
import org.ecangi.agent.iaaa.tools.PdfOcrRequest
import org.ecangi.agent.iaaa.tools.ReadDocumentNativeTool
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class DocumentsAndroidTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
    private val documents get() = File(app.filesDir, "documents").apply { mkdirs() }

    @Test fun createsAndReopensSevenFormatsAndOnlySharesAuthoredFiles() = runBlocking<Unit> {
        val tool = ActionGate.guard(DocumentsModule(app).tools.single { it.definition.name == DocumentsModule.TOOL })
        val title = "EAGLE-T3-${UUID.randomUUID()}"
        val table = JSONObject("""{"header":["Name","Count"],"rows":[["قلم & <\"",5]]}""")
        val blocks = JSONObject("""{"blocks":[{"type":"paragraph","text":"مرحبا بالعالم\nLatin text < & \""}]}""")
        val created = mutableListOf<File>()
        try {
            for (format in listOf("csv", "json", "md", "html", "docx", "xlsx", "pdf")) {
                val args = JSONObject().put("format", format).put("title", title)
                    .put("content", if (format in setOf("csv", "xlsx")) table else blocks)
                val receipt = JSONObject(withContext(PhoneIntents.Owner("Create a $format document")) { tool.execute(args) })
                assertTrue(receipt.toString(), receipt.getBoolean("saved"))
                assertTrue(receipt.toString(), receipt.getBoolean("readBack"))
                assertEquals(receipt.toString(), format != "pdf", receipt.getBoolean("verified"))
                assertEquals(receipt.toString(), format != "pdf", receipt.getBoolean("content_verified"))
                val file = File(documents, receipt.getString("file")).also { created += it }
                assertEquals(file.name, receipt.getString("filename"))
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
            val vision: suspend (File, Int) -> String = { pdf, page ->
                sent += page
                val jpeg = AndroidPdfPages(pdf).use { it.renderJpeg(page - 1, 2048) }
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, bounds)
                assertTrue(maxOf(bounds.outWidth, bounds.outHeight) in 1..2048)
                "Observed scan content"
            }
            val args = JSONObject().put("filename", file.name)
            val savedTool = ReadDocumentNativeTool(documents, pdfVision = vision)
            val denied = withContext(PdfOcrRequest.Budget() + PhoneIntents.Owner("What is a PDF?")) {
                JSONObject(savedTool.execute(args))
            }
            assertEquals("ok", denied.getString("status"))
            assertTrue(sent.isEmpty())
            assertEquals("[2]", denied.getJSONObject("coverage").getJSONArray("unread_pages").toString())
            for (allow in listOf(false, true)) {
                val approval = org.ecangi.agent.cleanv2.SessionToolApproval()
                val read = async(start = CoroutineStart.UNDISPATCHED) {
                    withContext(PdfOcrRequest.Budget() + PhoneIntents.Owner("What is a PDF?") +
                        org.ecangi.agent.iaaa.tools.PdfVisionConsent(approval)) {
                        JSONObject(savedTool.execute(args))
                    }
                }
                val card = requireNotNull(approval.pending.value)
                assertEquals("Google Gemini OCR", card.target)
                assertEquals(file.name + "\n2", card.preview)
                assertTrue(sent.isEmpty())
                approval.decide(card.id, allow)
                val response = read.await()
                if (allow) assertEquals(listOf(2), sent)
                else {
                    assertTrue(sent.isEmpty())
                    assertTrue(response.optString("reason").contains("No pages were sent"))
                }
                sent.clear()
            }
            val background = withContext(PdfOcrRequest.Budget() + PhoneIntents.Owner("Read this PDF") +
                PhoneIntents.Unattended) {
                JSONObject(savedTool.execute(args))
            }
            assertTrue(sent.isEmpty())
            assertEquals("[2]", background.getJSONObject("coverage").getJSONArray("unread_pages").toString())
            val attachedTool = ReadDocumentNativeTool(documents, selectedAttachment = file.name, pdfVision = vision)
            val allowed = withContext(PdfOcrRequest.Budget() + PhoneIntents.Owner("Read this PDF")) {
                JSONObject(attachedTool.execute(args))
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

    @Test fun readsEagleAuthoredArabicPdfByItsLeafAndActualCreatedPath() = runBlocking<Unit> {
        PDFBoxResourceLoader.init(app)
        val title = "ملاحظاتي-" + UUID.randomUUID().toString().take(8)
        val tool = ActionGate.guard(DocumentsModule(app).tools.single { it.definition.name == DocumentsModule.TOOL })
        val args = JSONObject().put("format", "pdf").put("title", title)
            .put("content", JSONObject("""{"blocks":[{"type":"paragraph","text":"تجربة الحفظ"}]}"""))
        val saved = JSONObject(withContext(PhoneIntents.Owner("أنشئ مستند PDF")) { tool.execute(args) })
        assertTrue(saved.toString(), saved.getBoolean("saved"))
        val path = saved.getString("file")
        val file = File(documents, path)
        try {
            val reader = ReadDocumentNativeTool(documents)
            for (name in listOf(saved.getString("filename"), path)) {
                val result = JSONObject(reader.execute(JSONObject().put("filename", name)))
                assertEquals(result.toString(), "ok", result.getString("status"))
                assertTrue(result.toString(), result.getString("text").contains("تجربة الحفظ"))
                assertTrue(result.getJSONObject("coverage").getJSONArray("text_pages").length() > 0)
            }
        } finally { file.delete() }
    }

    @Test fun readsArabicAndLatinLinesInLogicalOrderWithoutReversingLatin() = runBlocking<Unit> {
        PDFBoxResourceLoader.init(app)
        val title = "Bidi-" + UUID.randomUUID().toString().take(8)
        val expectedArabic = "مرحبا بالعالم الجديد"
        val expectedLatin = "Invoice number 123"
        val tool = ActionGate.guard(DocumentsModule(app).tools.single { it.definition.name == DocumentsModule.TOOL })
        val blocks = org.json.JSONArray()
            .put(JSONObject().put("type", "paragraph").put("text", expectedArabic))
            .put(JSONObject().put("type", "paragraph").put("text", expectedLatin))
        val args = JSONObject().put("format", "pdf").put("title", title)
            .put("content", JSONObject().put("blocks", blocks))
        val saved = JSONObject(withContext(PhoneIntents.Owner("أنشئ مستند PDF")) { tool.execute(args) })
        assertTrue(saved.toString(), saved.getBoolean("saved"))
        val file = File(documents, saved.getString("file"))
        try {
            val result = JSONObject(ReadDocumentNativeTool(documents).execute(
                JSONObject().put("filename", saved.getString("file"))))
            assertEquals(result.toString(), "ok", result.getString("status"))
            val actual = result.getString("text")
            assertTrue(actual, actual.contains(expectedArabic))
            assertTrue(actual, actual.contains(expectedLatin))
            assertTrue(actual, actual.indexOf(expectedArabic) < actual.indexOf(expectedLatin))
            // The same file met on the web is read the same way.
            val web = org.ecangi.agent.iaaa.WebPdf.text(file.readBytes()).orEmpty()
            assertTrue(web, web.contains(expectedArabic) && web.contains(expectedLatin))
        } finally { file.delete() }
    }
}
