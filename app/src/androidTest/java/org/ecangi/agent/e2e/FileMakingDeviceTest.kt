package org.ecangi.agent.e2e

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import kotlinx.coroutines.runBlocking
import org.ecangi.agent.cleanv2.FilePage
import org.ecangi.agent.cleanv2.openForViewing
import org.ecangi.agent.iaaa.documents.DocumentsModule
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** ART: files made by the real tool on the phone: paper, tables, charts, Arabic, and opened again. */
@RunWith(AndroidJUnit4::class)
class FileMakingDeviceTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
    private val made = ArrayList<File>()

    @Before fun ready() = PDFBoxResourceLoader.init(app)
    @After fun clean() { made.forEach { it.delete() } }

    private val content = """{"page":{"size":"A5","orientation":"landscape"},"blocks":[
        {"type":"heading","level":1,"text":"ملخص الشهر"},{"type":"paragraph","text":"Total sales"},
        {"type":"table","header":["الشهر","المبلغ"],"rows":[${(1..60).joinToString(",") { "[\"بند $it\",$it]" }}]},
        {"type":"chart","kind":"bar","title":"Sales","labels":["Jan","Feb"],"values":[120,180],"unit":"USD","source":"Invoices"},
        {"type":"chart","kind":"pie","title":"Costs","labels":["Rent","Food"],"values":[3,1]}]}"""

    private fun make(format: String): Pair<File, JSONObject> = runBlocking {
        val tool = DocumentsModule(app).tools.single { it.definition.name == DocumentsModule.TOOL }
        val receipt = JSONObject(tool.execute(JSONObject().put("format", format).put("title", "EAGLE-ART-${System.nanoTime()}")
            .put("content", JSONObject(content))))
        assertTrue("$format: $receipt", receipt.optBoolean("saved"))
        File(app.filesDir, "documents/" + receipt.getString("file")).also { made += it } to receipt
    }

    @Test fun aPdfHasTheAskedPaperItsTableOverPagesAndItsChartsInColour() {
        val (file, receipt) = make("pdf")
        val colours = HashSet<Int>()
        PdfRenderer(ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)).use { pdf ->
            assertTrue("a long table goes on", pdf.pageCount >= 5)
            for (index in 0 until pdf.pageCount) pdf.openPage(index).use { page ->
                assertEquals(595 to 420, page.width to page.height)
                val picture = Bitmap.createBitmap(page.width, page.height, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }
                page.render(picture, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                val pixels = IntArray(picture.width * picture.height)
                picture.getPixels(pixels, 0, picture.width, 0, 0, picture.width, picture.height)
                colours += pixels.toHashSet()
                assertTrue("page ${index + 1} is not empty", pixels.any { it != Color.WHITE })
            }
        }
        assertTrue("the bars and the second slice", colours.containsAll(listOf(0xFF0369A1.toInt(), 0xFFEA580C.toInt())))
        val words = Regex("PDF words read again: (\\d+) of (\\d+)").find(receipt.getJSONArray("checks").toString())!!
        val (found, asked) = words.destructured
        assertTrue(words.value, found.toInt() * 10 >= asked.toInt() * 8)
    }

    @Test fun wordAndPowerPointOpenAgainWithTheirHeadingsAndTables() = runBlocking {
        val (word, receipt) = make("docx")
        assertTrue(receipt.toString(), receipt.getBoolean("content_verified"))
        val shown = openForViewing(word).pages!!
        val text = (0 until shown.count).joinToString("\n") { shown.text(it) }
        assertTrue(shown.page(0) is FilePage.Document && "ملخص الشهر" in text && "بند 60 | 60" in text)
        val (show, proof) = make("pptx")
        assertTrue(proof.toString(), proof.getBoolean("content_verified"))
        assertTrue(openForViewing(show).pages!!.count >= 6)
    }
}
