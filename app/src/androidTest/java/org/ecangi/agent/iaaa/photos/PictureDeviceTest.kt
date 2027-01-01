package org.ecangi.agent.iaaa.photos

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.exifinterface.media.ExifInterface
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.ecangi.agent.cleanv2.FilePages
import org.ecangi.agent.cleanv2.VisionPicture
import org.ecangi.agent.iaaa.ExecutionOutcomeGuard
import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.ecangi.agent.iaaa.documents.DocumentsModule
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayInputStream
import java.io.File
import java.util.UUID

/** Area IMG of the 462 standards with Android's own picture code: turning, cutting, changing and privacy. No network. */
@RunWith(AndroidJUnit4::class)
class PictureDeviceTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val folder get() = File(context.filesDir, "documents").apply { mkdirs() }
    private val stem = "picture-" + UUID.randomUUID().toString().take(8)

    @Before fun fresh() = ScreenPolicy.resume()

    @After fun clean() {
        listOf(folder, File(folder, "created")).forEach { dir ->
            dir.listFiles().orEmpty().filter { it.name.startsWith(stem) }.forEach { it.delete() } }
    }

    /** Red at the top left, blue everywhere else. */
    private fun picture(ending: String, width: Int, height: Int): File {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(Color.BLUE)
        Canvas(bitmap).drawRect(0f, 0f, width / 4f, height / 4f, Paint().apply { color = Color.RED })
        val format = if (ending == "png") Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
        return File(folder, "$stem.$ending").also { file -> file.outputStream().use { bitmap.compress(format, 95, it) } }
    }

    private fun edit(file: File, change: String): JSONObject = runBlocking {
        JSONObject(DocumentsModule(context).tools.first { it.definition.name == "edit_document" }
            .execute(JSONObject().put("file", file.name).put("picture", JSONObject(change))))
    }

    private fun made(answer: JSONObject): Bitmap {
        assertTrue(answer.toString(), answer.optBoolean("verified"))
        return BitmapFactory.decodeFile(File(folder, answer.getString("file")).path)
    }

    private fun isRed(colour: Int) = Color.red(colour) > 200 && Color.blue(colour) < 60

    @Test fun whatIsSentIsUprightAndCarriesNoPlaceOrPhone() {                 // IMG-08, IMG-15
        val file = picture("jpg", 400, 200)
        ExifInterface(file.path).apply {
            setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_ROTATE_90.toString())
            setLatLong(33.89, 35.5)
            setAttribute(ExifInterface.TAG_MODEL, "His phone")
            saveAttributes()
        }
        val sent = VisionPicture.jpegs(file).single()
        val note = ExifInterface(ByteArrayInputStream(sent))
        assertNull(note.latLong)
        assertNull(note.getAttribute(ExifInterface.TAG_MODEL))
        val seen = BitmapFactory.decodeByteArray(sent, 0, sent.size)
        assertEquals(200 to 400, seen.width to seen.height)
        assertTrue("the red corner is at the top right after a quarter turn", isRed(seen.getPixel(190, 10)))
    }

    @Test fun aLongScreenshotIsReadAndShownInSharpPieces() = runBlocking {    // IMG-07, IMG-09
        val file = picture("png", 540, 6_000)
        val sent = VisionPicture.jpegs(file)
        assertTrue(sent.size > 1)
        sent.forEach { part -> assertEquals(540, BitmapFactory.decodeByteArray(part, 0, part.size).width) }
        val shown = FilePages.of(file)
        assertEquals(sent.size, shown.count)
    }

    @Test fun aBoxHidesOnlyItsPlaceAndTheFirstPictureStays() {                // IMG-13, IMG-14
        val file = picture("png", 200, 100)
        val before = file.readBytes()
        val answer = edit(file, """{"cover":[[0,0,25,25]]}""")
        val copy = made(answer)
        val first = BitmapFactory.decodeFile(file.path)
        assertArrayEquals(before, file.readBytes())
        for (x in 0 until 200 step 5) for (y in 0 until 100 step 5)
            assertEquals("$x,$y", if (x < 50 && y < 25) Color.BLACK else first.getPixel(x, y), copy.getPixel(x, y))
        assertEquals(file.name, answer.getString("previous"))
        val record = ToolExecutionRecord("1", "edit_document", true, answer.toString())
        val reference = "created/${answer.getString("filename")}"
        val outputs = ExecutionOutcomeGuard.savedFiles(listOf(record))
        assertEquals("the new picture is shown in the chat with its exact authored identity", listOf(reference), outputs)
        val selected = org.ecangi.agent.cleanv2.components.OutputFiles.locate(context.filesDir, outputs.single())
        assertEquals(File(folder, answer.getString("file")).canonicalFile, selected?.canonicalFile)
        val collision = File(context.filesDir, "agent_outputs/${answer.getString("filename")}")
        collision.parentFile!!.mkdirs()
        try {
            collision.writeText("synthetic different file")
            assertNull(org.ecangi.agent.cleanv2.components.OutputFiles.locate(context.filesDir, answer.getString("filename")))
            assertArrayEquals(File(folder, answer.getString("file")).readBytes(),
                org.ecangi.agent.cleanv2.components.OutputFiles.locate(context.filesDir, reference)!!.readBytes())
        } finally { collision.delete() }
    }

    @Test fun turningCroppingShrinkingAndColoursDoWhatTheySay() {             // IMG-13
        val file = picture("png", 200, 100)
        made(edit(file, """{"rotate":90}""")).let {
            assertEquals(100 to 200, it.width to it.height)
            assertTrue(isRed(it.getPixel(95, 5)))
        }
        made(edit(file, """{"crop":[0,0,25,25]}""")).let {
            assertEquals(50 to 25, it.width to it.height)
            assertTrue(isRed(it.getPixel(25, 12)))
        }
        made(edit(file, """{"max_side":100}""")).let { assertEquals(100 to 50, it.width to it.height) }
        made(edit(file, """{"grey":true}""")).getPixel(150, 80).let { assertEquals(Color.red(it), Color.blue(it)) }
        made(edit(file, """{"brightness":60}""")).getPixel(150, 80).let { assertTrue(Color.red(it) > 50) }
        val jpeg = edit(file, """{"format":"jpeg"}""")
        assertTrue(jpeg.getString("filename").endsWith(".jpg"))
    }

    @Test fun aBrokenPictureOrNoChangeMakesNoFile() {
        val broken = File(folder, "$stem.jpg").apply { writeText("not a picture") }
        listOf(edit(broken, """{"rotate":90}"""), edit(picture("png", 20, 20), "{}")).forEach {
            assertFalse(it.optBoolean("saved"))
        }
    }
}
