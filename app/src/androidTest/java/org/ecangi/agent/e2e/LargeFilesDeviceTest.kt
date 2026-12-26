package org.ecangi.agent.e2e

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.common.PDStream
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.cos.COSName
import kotlinx.coroutines.runBlocking
import org.ecangi.agent.cleanv2.VisionPicture
import org.ecangi.agent.iaaa.perf.MemoryRoom
import org.ecangi.agent.iaaa.tools.formats.PdfFormatAdapter
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.File
import java.security.SecureRandom

/** REL-04, 05, 17: files at the largest sizes Eagle takes, on a real phone's memory. */
@RunWith(AndroidJUnit4::class)
class LargeFilesDeviceTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
    private val folder = File(app.cacheDir, "large-${System.nanoTime()}")
    private val memory = MemoryRoom.free

    @Before fun ready() { folder.mkdirs(); PDFBoxResourceLoader.init(app) }
    @After fun clean() { MemoryRoom.free = memory; folder.deleteRecursively() }

    @Test fun aNineteenMegabytePdfIsReadToItsLastPage() {
        val file = File(folder, "large.pdf")
        val pages = 40
        PDDocument().use { document ->
            repeat(pages) { number ->
                val page = PDPage(PDRectangle.A4)
                document.addPage(page)
                PDPageContentStream(document, page).use {
                    it.beginText(); it.setFont(PDType1Font.HELVETICA, 14f); it.newLineAtOffset(60f, 700f)
                    it.showText("Contract page ${number + 1} of $pages"); it.endText()
                }
                // The weight of a scanned page beside its words.
                page.cosObject.setItem(COSName.getPDFName("EagleWeight"),
                    PDStream(document, ByteArrayInputStream(ByteArray(WEIGHT / pages).also(SecureRandom()::nextBytes))))
            }
            document.save(file)
        }
        assertTrue("${file.length()} bytes", file.length() in 18_000_000..20_971_520)
        val text = runBlocking { PdfFormatAdapter().extractText(file) }
        assertTrue("first page", "Contract page 1 of $pages" in text)
        assertTrue("last page", "Contract page $pages of $pages" in text)
    }

    @Test fun aPictureOfThirtyMillionPointsIsPreparedAndStaysReadable() {
        val file = photo()
        val made = VisionPicture.jpegs(file).single()
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(made, 0, made.size, size)
        assertEquals("the long side", 2048, maxOf(size.outWidth, size.outHeight))
    }

    @Test fun onAPhoneShortOfMemoryItIsOpenedSmallerInsteadOfFailing() {
        val file = photo()
        MemoryRoom.free = { 0L }
        val made = VisionPicture.jpegs(file).single()
        val picture = requireNotNull(BitmapFactory.decodeByteArray(made, 0, made.size))
        assertTrue("${picture.width}", picture.width >= 1_000)
        assertTrue("the drawn square is still there", Color.red(picture.getPixel(picture.width / 4, picture.height / 2)) > 200)
        picture.recycle()
    }

    /** 6000 x 5000 points, the left half red. */
    private fun photo(): File = File(folder, "photo.jpg").also { file ->
        val bitmap = Bitmap.createBitmap(6_000, 5_000, Bitmap.Config.RGB_565)
        Canvas(bitmap).drawRect(0f, 0f, 3_000f, 5_000f, Paint().apply { color = Color.RED })
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        bitmap.recycle()
    }

    private companion object { const val WEIGHT = 19_000_000 }
}
