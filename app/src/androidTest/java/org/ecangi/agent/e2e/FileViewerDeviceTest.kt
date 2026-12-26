package org.ecangi.agent.e2e

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.ecangi.agent.cleanv2.FilePages
import org.ecangi.agent.cleanv2.ViewProblem
import org.ecangi.agent.cleanv2.components.fileViewer
import org.ecangi.agent.cleanv2.tr
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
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

    private fun await(text: String) = compose.waitUntil(15_000) {
        compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
    }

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
}
