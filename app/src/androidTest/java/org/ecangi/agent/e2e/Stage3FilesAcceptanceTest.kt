package org.ecangi.agent.e2e

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.SaveToFileNativeTool
import org.ecangi.agent.iaaa.tools.ReadDocumentNativeTool
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(AndroidJUnit4::class)
class Stage3FilesAcceptanceTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun actualAndroidSavePublishesVerifiedBytesAndRefusesOverwrite() = runBlocking {
        val stem = "stage3-" + UUID.randomUUID()
        val folder = File(context.filesDir, "agent_outputs")
        val text = File(folder, "$stem.txt")
        val pdf = File(folder, "$stem.pdf")
        val tool = SaveToFileNativeTool(context)
        suspend fun save(file: File, content: String) = JSONObject(tool.execute(JSONObject()
            .put("filename", file.name).put("content", content)))
        fun digest(file: File) = MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString("") { "%02x".format(it) }
        try {
            val body = "تقرير إيجل\nStage 3"
            val result = save(text, body)
            assertEquals(body, text.readText())
            assertTrue(result.getBoolean("readBack"))
            assertEquals(digest(text), result.getString("sha256"))
            assertEquals(text.length(), result.getLong("bytes"))
            assertTrue(runCatching { save(text, "different") }.isFailure)
            assertEquals(body, text.readText())
            val pdfReceipt = save(pdf, "# Stage 3\nParagraph")
            assertEquals("structural", pdfReceipt.getString("verification"))
            assertTrue(pdfReceipt.getInt("pages") > 0)
            assertEquals(digest(pdf), pdfReceipt.getString("sha256"))
        } finally {
            text.delete()
            pdf.delete()
        }
        Unit
    }

    @Test fun documentToolKeepsSparseExcelCoordinatesAndFormulaInAndroid() = runBlocking {
        val folder = File(context.cacheDir, "stage3-" + UUID.randomUUID()).apply { check(mkdirs()) }
        try {
            val workbook = File(folder, "sample.xlsx")
            val placed = """<worksheet><sheetData><row r="7"><c r="B7"><v>123</v></c><c r="D7"/>
                <c r="F7"><f>B7*2</f><v>246</v></c></row></sheetData></worksheet>"""
            ZipOutputStream(workbook.outputStream()).use { zip ->
                zip.putNextEntry(ZipEntry("xl/worksheets/sheet1.xml"))
                zip.write(placed.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
            val read = JSONObject(ReadDocumentNativeTool(folder).execute(JSONObject().put("filename", workbook.name)))
            assertEquals("ok", read.getString("status"))
            val result = read.getString("text")
            assertTrue(result, result.contains("Rows 1–6: blank"))
            assertTrue(result, result.contains("B7=\"123\"; C7:C7=blank; D7=blank; E7:E7=blank; F7=formula=\"B7*2\", cached=\"246\""))
        } finally { folder.deleteRecursively() }
        Unit
    }
}
