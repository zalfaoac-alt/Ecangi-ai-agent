package org.ecangi.agent.e2e

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.async
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import org.ecangi.agent.cleanv2.ImageAnalysisIssue
import org.ecangi.agent.cleanv2.VisionImage
import org.ecangi.agent.iaaa.SaveToFileNativeTool
import org.ecangi.agent.iaaa.execution.StepVerifier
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
            assertTrue(result.getBoolean("content_verified"))
            assertTrue(StepVerifier.verify("save_to_file", true, result.toString()).verified)
            assertEquals(digest(text), result.getString("sha256"))
            assertEquals(text.length(), result.getLong("bytes"))
            assertTrue(runCatching { save(text, "different") }.isFailure)
            assertEquals(body, text.readText())
            val pdfReceipt = save(pdf, "# Stage 3\nParagraph")
            assertEquals("structural", pdfReceipt.getString("verification"))
            assertTrue(pdfReceipt.getBoolean("structural_verified"))
            assertFalse(pdfReceipt.getBoolean("content_verified"))
            assertEquals(StepVerifier.Status.EXECUTED, StepVerifier.verify("save_to_file", true, pdfReceipt.toString()).status)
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
    @Test fun androidReadsAnExcelNamespacePrefixWithoutLosingCells() = runBlocking {
        val folder = File(context.cacheDir, "stage3-excel-" + UUID.randomUUID()).apply { check(mkdirs()) }
        try {
            val uri = "http://schemas.openxmlformats.org/spreadsheetml/2006/main"
            val plain = """<worksheet xmlns="$uri"><sheetData><row r="2"><c r="B2" t="inlineStr"><is><t>متر</t></is></c>
                <c r="D2"><f>12*2</f><v>24</v></c></row></sheetData></worksheet>"""
            val prefixed = plain.replace("xmlns=", "xmlns:x=").replace(Regex("(<\\/?)(\\w+)"), "$1x:$2")
            suspend fun read(name: String, xml: String): JSONObject {
                ZipOutputStream(File(folder, name).outputStream()).use { zip ->
                    zip.putNextEntry(ZipEntry("xl/worksheets/sheet1.xml"))
                    zip.write(xml.toByteArray())
                    zip.closeEntry()
                }
                return JSONObject(ReadDocumentNativeTool(folder).execute(JSONObject().put("filename", name)))
            }
            val a = read("plain.xlsx", plain)
            val b = read("prefixed.xlsx", prefixed)
            assertEquals(a.getString("text"), b.getString("text"))
            assertTrue(b.getString("text").contains("""B2="متر"; C2:C2=blank; D2=formula="12*2", cached="24""""))
            assertTrue(b.getJSONObject("coverage").getBoolean("complete_document"))
            val broken = read("broken.xlsx", plain.substringBeforeLast("</worksheet>"))
            assertEquals("error", broken.getString("status"))
            assertFalse(broken.has("coverage"))
        } finally { folder.deleteRecursively() }
        Unit
    }

    @Test fun AndroidReaderReportsWhatWasReturnedAndHowToContinue() = runBlocking {
        val folder = File(context.cacheDir, "coverage-" + UUID.randomUUID()).apply { check(mkdirs()) }
        try {
            val input = "a".repeat(23_999) + "😀" + "Z".repeat(2000)
            val file = File(folder, "large.txt").apply { writeText(input) }
            val tool = ReadDocumentNativeTool(folder)
            val args = JSONObject().put("filename", file.name).put("max_chars", 24_000)
            val first = JSONObject(tool.execute(args))
            val scope = first.getJSONObject("coverage")
            assertEquals(23_999, scope.getInt("next_offset"))
            assertEquals(input.length, scope.getInt("total_chars"))
            assertEquals(2002, scope.getInt("remaining_chars"))
            assertFalse(scope.getBoolean("complete_document"))
            val next = JSONObject(tool.execute(args.put("offset", scope.getInt("next_offset"))))
            assertEquals(input, first.getString("text") + next.getString("text"))
            assertEquals(0, next.getJSONObject("coverage").getInt("remaining_chars"))
        } finally { folder.deleteRecursively() }
        Unit
    }

    @Test fun AndroidImagePathHandlesLargeCorruptUnsupportedAndSendFailureWithoutLeakingBitmap() = runBlocking {
        val folder = File(context.cacheDir, "images-" + UUID.randomUUID()).apply { check(mkdirs()) }
        try {
            val photo = File(folder, "large.png")
            val large = android.graphics.Bitmap.createBitmap(3600, 2160, android.graphics.Bitmap.Config.ARGB_8888)
            try {
                large.eraseColor(android.graphics.Color.BLUE)
                photo.outputStream().use { assertTrue(large.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)) }
            } finally { large.recycle() }
            val obs = VisionImage.analyze(photo, "synthetic offline") { jpeg, _ ->
                val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                val first = jpeg.single()
                android.graphics.BitmapFactory.decodeByteArray(first, 0, first.size, bounds)
                assertEquals(1600, bounds.outWidth)
                assertEquals(960, bounds.outHeight)
                "offline image observation"
            }
            assertEquals("offline image observation", obs)
            var used: android.graphics.Bitmap? = null
            val failedDecodeConsumer = runCatching { VisionImage.withDecoded(photo) {
                used = it
                throw java.io.IOException("test consumer failure")
            } }
            assertTrue(failedDecodeConsumer.isFailure)
            assertTrue(requireNotNull(used).isRecycled)

            val corrupt = File(folder, "corrupt.jpg").apply { writeText("not an image") }
            val unsupported = File(folder, "unsupported.gif").apply { writeText("not sent") }
            val oversized = File(folder, "oversized.jpg")
            java.io.RandomAccessFile(oversized, "rw").use { it.setLength(20L * 1024 * 1024 + 1) }
            for ((source, reason) in listOf(corrupt to ImageAnalysisIssue.Reason.CORRUPT,
                unsupported to ImageAnalysisIssue.Reason.UNSUPPORTED, oversized to ImageAnalysisIssue.Reason.TOO_LARGE)) {
                val err = runCatching { VisionImage.analyze(source, "test") { _, _ -> error("must not send") } }.exceptionOrNull()
                assertEquals(reason, (err as? ImageAnalysisIssue)?.reason)
            }
            val err = runCatching { VisionImage.analyze(photo, "offline failure") { _, _ -> throw java.io.IOException("unavailable") } }
                .exceptionOrNull()
            assertEquals(ImageAnalysisIssue.Reason.SEND_FAILED, (err as? ImageAnalysisIssue)?.reason)
        } finally { folder.deleteRecursively() }
        Unit
    }

    @Test fun cancellingAnAndroidImageSendDropsItsLateResponse() = runBlocking {
        val file = File.createTempFile("vision-cancel-", ".jpg", context.cacheDir)
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        try {
            val photo = android.graphics.Bitmap.createBitmap(32, 32, android.graphics.Bitmap.Config.ARGB_8888)
            try { file.outputStream().use { photo.compress(android.graphics.Bitmap.CompressFormat.JPEG, 85, it) } }
            finally { photo.recycle() }
            var published = false
            val request = async {
                VisionImage.analyze(file, "cancel this fixture") { _, _ ->
                    withContext(NonCancellable) { started.complete(Unit); release.await(); "late analysis" }
                }
                published = true
            }
            try {
                kotlinx.coroutines.withTimeout(4000) { started.await() }
                request.cancel()
                release.complete(Unit)
                try { request.await(); fail("not cancelled") } catch (_: CancellationException) { }
                assertFalse(published)
            } finally { release.complete(Unit); request.cancel(); request.join() }
        } finally { file.delete() }
        Unit
    }
}
