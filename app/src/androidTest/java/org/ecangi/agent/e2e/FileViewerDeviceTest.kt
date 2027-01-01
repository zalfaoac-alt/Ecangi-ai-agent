package org.ecangi.agent.e2e

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.ecangi.agent.cleanv2.AndroidPdfPages
import org.ecangi.agent.cleanv2.FilePages
import org.ecangi.agent.cleanv2.ViewProblem
import org.ecangi.agent.cleanv2.components.AttachmentThumb
import org.ecangi.agent.cleanv2.components.fileViewer
import org.ecangi.agent.cleanv2.VisionPicture
import org.ecangi.agent.cleanv2.components.uprightPicture
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import org.ecangi.agent.cleanv2.tr
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** PRV: real files on a real screen: pages, tables, zoom, search, page steps, origin and exact reasons. */
@RunWith(AndroidJUnit4::class)
class FileViewerDeviceTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val app get() = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
    private val folder get() = File(app.filesDir, "documents/viewer-test")

    @Before fun fresh() { folder.deleteRecursively(); folder.mkdirs() }
    @After fun clean() { folder.deleteRecursively() }

    private fun file(name: String) = File(folder, name)

    private fun pdf(pages: Int) = file("a.pdf").apply {
        val document = PdfDocument()
        repeat(pages) { at ->
            val page = document.startPage(PdfDocument.PageInfo.Builder(300, 400, at + 1).create())
            page.canvas.drawText("Invoice${if (at % 2 == 1) " Total" else ""} ${at + 1}", 20f, 60f, Paint().apply { textSize = 24f })
            document.finishPage(page)
        }
        outputStream().use(document::writeTo)
        document.close()
    }

    private fun show(file: File) = compose.setContent { MaterialTheme { fileViewer(file, onOutside = null) {} } }

    private fun await(text: String) = try {
        compose.waitUntil(15_000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
    } catch (late: ComposeTimeoutException) {
        throw AssertionError("'$text' is not there, but: ${shown()}", late)
    }

    private fun shown(): List<String> = compose.onAllNodes(isRoot()).fetchSemanticsNodes().flatMap(::words)
    private fun words(node: SemanticsNode): List<String> =
        node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } + node.children.flatMap(::words)

    @Test fun aPdfHasPagesSearchStepsAndASlider() {
        show(pdf(12))
        await(tr("صفحة %s من %s", 1, 12))
        compose.onNodeWithTag("eagle-page-slider").assertIsDisplayed()
        compose.onNodeWithContentDescription(tr("الصفحة التالية")).performClick()
        await(tr("صفحة %s من %s", 2, 12))
        compose.onNode(hasSetTextAction()).performTextReplacement("total")
        await("1/6")
        compose.onNodeWithContentDescription(tr("النتيجة التالية")).performClick()
        await("2/6")
        await(tr("صفحة %s من %s", 4, 12))
        compose.onNodeWithContentDescription(tr("النتيجة السابقة")).performClick()
        await("1/6")
        compose.onNodeWithContentDescription(tr("طباعة")).assertIsDisplayed()
    }

    @Test fun aPictureOpensAndTwoTapsBringItCloser() {
        val picture = Bitmap.createBitmap(400, 300, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.RED) }
        file("p.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
        show(file("p.png"))
        compose.waitUntil(15_000) { compose.onAllNodesWithTag("eagle-picture").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("eagle-picture").performTouchInput { doubleClick() }
        val closer = tr("التكبير %s×", "2.5")
        compose.waitUntil(5_000) {
            compose.onAllNodesWithTag("eagle-picture").fetchSemanticsNodes()
                .any { it.config.getOrNull(SemanticsProperties.StateDescription) == closer }
        }
    }

    @Test fun aWorkbookIsATableAndItsWordsAreFound() {
        ZipOutputStream(file("b.xlsx").outputStream()).use { out ->
            out.putNextEntry(ZipEntry("xl/worksheets/sheet1.xml"))
            out.write(("<sheetData><row><c r=\"A1\" t=\"inlineStr\"><is><t>الصنف</t></is></c><c r=\"B1\"><v>75</v></c></row>" +
                "</sheetData>").toByteArray())
            out.closeEntry()
        }
        show(file("b.xlsx"))
        await("الصنف")
        compose.onNodeWithTag("eagle-sheet").assertIsDisplayed()
        compose.onNodeWithText("75").assertIsDisplayed()
        compose.onNode(hasSetTextAction()).performTextReplacement("لا يوجد")
        await(tr("لا نتائج"))
    }

    /** PRV-15: a sent picture that is gone is no empty square: it says so, and a tap gives the exact reason. */
    @Test fun aSentPictureThatIsGoneSaysSoAndATapSaysWhy() {
        File(app.filesDir, "documents/broken-test.jpg").delete()
        compose.setContent { MaterialTheme { AttachmentThumb("broken-test.jpg", 160) } }
        await(tr("تعذّر عرض الصورة"))
        compose.onNodeWithTag("eagle-broken-picture").performClick()
        await(ViewProblem.GONE.words())
    }

    @Test fun aSentPictureThatIsDamagedSaysSoToo() {
        val broken = File(app.filesDir, "documents/broken-test.jpg").apply { parentFile!!.mkdirs(); writeText("not a picture") }
        try {
            compose.setContent { MaterialTheme { AttachmentThumb("broken-test.jpg", 96) } }
            await(tr("تعذّر عرض الصورة"))
            compose.onNodeWithTag("eagle-broken-picture").performClick()
            await(ViewProblem.DAMAGED.words())
        } finally { broken.delete() }
    }

    /** PRV-08: beyond page 300 too, and a page without words is named instead of a plain "no results". */
    @Test fun theSearchReachesTheLastPageOfALongPdf() {
        show(pdf(303))
        await(tr("صفحة %s من %s", 1, 303))
        compose.onNode(hasSetTextAction()).performTextReplacement("Invoice 303")
        compose.waitUntil(60_000) { compose.onAllNodesWithText("1/1").fetchSemanticsNodes().isNotEmpty() }
        await(tr("صفحة %s من %s", 303, 303))
    }

    @Test fun aPageWithoutWordsIsNamedByTheSearch() {
        val document = PdfDocument()
        document.finishPage(document.startPage(PdfDocument.PageInfo.Builder(300, 400, 1).create()))
        file("blank.pdf").outputStream().use(document::writeTo)
        document.close()
        show(file("blank.pdf"))
        await(tr("ابحث في الملف"))
        compose.onNode(hasSetTextAction()).performTextReplacement("x")
        await(tr("صفحات بلا نص مكتوب (صور أو فارغة): %s من %s. البحث لا يشملها.", 1, 1))
    }

    /** A refused file must not harm the next ones: before Android 9 it shut the phone's PDF engine down. */
    @Test fun damagedPdfsDoNotStopTheSoundOnes() {
        val damaged = file("broken.pdf").apply { writeText("not a pdf") }
        AndroidPdfPages(pdf(2).copyTo(file("open.pdf"), true)).use { open ->
            repeat(4) { time ->
                assertNotNull("time $time", runCatching { AndroidPdfPages(damaged) }.exceptionOrNull())
                Runtime.getRuntime().gc()
                System.runFinalization()
                val read = runCatching { AndroidPdfPages(pdf(time + 1)).use { it.count to it.renderJpeg(0, 200).size } }
                assertEquals("time $time: ${read.exceptionOrNull()}", time + 1, read.getOrNull()?.first)
            }
            assertTrue(open.renderJpeg(1, 200).isNotEmpty())
        }
    }

    @Test fun aDamagedFileSaysExactlyWhy() {
        file("d.pdf").writeText("not a pdf")
        show(file("d.pdf"))
        await(ViewProblem.DAMAGED.words())
    }

    @Test fun onlyRealPagesHaveACover() {
        val cover = FilePages.cover(pdf(1), 200)
        assertNotNull(cover)
        assertEquals(true, maxOf(cover!!.width, cover.height) <= 400)
        assertNull(FilePages.cover(file("d.pdf").apply { writeText("x") }, 200))
        assertNull(FilePages.cover(file("n.txt").apply { writeText("x") }, 200))
    }

    /** IMG-08, Dot 63accf68: a photo with any of the eight orientation notes looks the same on the screen and to the model. */
    @Test fun everyOrientationNoteIsFollowed() {
        val upright = Bitmap.createBitmap(60, 40, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.WHITE)
            for (x in 0 until 20) for (y in 0 until 20) setPixel(x, y, Color.RED)   // red top left, blue bottom right
            for (x in 40 until 60) for (y in 20 until 40) setPixel(x, y, Color.BLUE)
        }
        for (note in 1..8) {
            val stored = file("photo$note.jpg")
            // The stored picture is what the phone's sensor saw: the upright one with the note undone.
            val undo = android.graphics.Matrix().apply {
                val turn = mapOf(3 to 180f, 4 to 180f, 5 to 270f, 6 to 90f, 7 to 90f, 8 to 270f)[note] ?: 0f
                postRotate(-turn)
                if (note in setOf(2, 4, 5, 7)) postScale(-1f, 1f)
            }
            val sensor = Bitmap.createBitmap(upright, 0, 0, 60, 40, undo, true)
            stored.outputStream().use { sensor.compress(Bitmap.CompressFormat.JPEG, 100, it) }
            androidx.exifinterface.media.ExifInterface(stored.path).apply {
                setAttribute(androidx.exifinterface.media.ExifInterface.TAG_ORIENTATION, note.toString()); saveAttributes() }
            for (shown in listOf(uprightPicture(stored, 60)!!, VisionPicture.piece(stored, 0))) {
                assertEquals("$note", 60 to 40, shown.width to shown.height)
                shown.getPixel(8, 8).let { assertEquals("red $note", true, Color.red(it) > 180 && Color.blue(it) < 90) }
                shown.getPixel(52, 32).let { assertEquals("blue $note", true, Color.blue(it) > 180 && Color.red(it) < 90) }
            }
        }
    }

    /** ACC-08, ACC-12: without a finger on the picture it still comes closer; what went wrong is announced. */
    @Test fun aScreenReaderZoomsAndHearsWhatIsWrong() {
        val picture = file("b.png").apply { outputStream().use {
            Bitmap.createBitmap(50, 50, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it) } }
        var shown by androidx.compose.runtime.mutableStateOf(picture)
        compose.setContent { MaterialTheme { fileViewer(shown, onOutside = null) {} } }
        compose.waitUntil(15_000) { compose.onAllNodesWithTag("eagle-picture").fetchSemanticsNodes().isNotEmpty() }
        val node = compose.onNodeWithTag("eagle-picture")
        val closer = node.fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsActions.CustomActions].first { it.label == tr("تكبير الصورة") }
        compose.runOnIdle { closer.action() }
        compose.waitForIdle()
        assertEquals(tr("التكبير %s×", "1.6"), node.fetchSemanticsNode().config[SemanticsProperties.StateDescription])
        shown = file("c.pdf").apply { writeText("no pdf") }
        compose.waitUntil(15_000) { compose.onAllNodesWithTag("eagle-file-problem").fetchSemanticsNodes().isNotEmpty() }
        assertNotNull(compose.onNodeWithTag("eagle-file-problem").fetchSemanticsNode().config.getOrNull(SemanticsProperties.LiveRegion))
    }
}
