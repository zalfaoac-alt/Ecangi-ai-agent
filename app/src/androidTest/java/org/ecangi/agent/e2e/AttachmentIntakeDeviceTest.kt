package org.ecangi.agent.e2e

import android.content.ClipData
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.os.Bundle
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.ecangi.agent.cleanv2.CameraCapture
import org.ecangi.agent.cleanv2.ChatHistoryManager
import org.ecangi.agent.cleanv2.CleanChatActivity
import org.ecangi.agent.cleanv2.FileIntake
import org.ecangi.agent.cleanv2.FilePickerHelper
import org.ecangi.agent.cleanv2.components.OutputFiles
import org.ecangi.agent.iaaa.tools.ReadDocumentNativeTool
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** ATT: files that come from another app's process, through Android's own resolver and share sheet addresses. */
@RunWith(AndroidJUnit4::class)
class AttachmentIntakeDeviceTest : InstrumentationBase() {
    @get:Rule(order = 2) val compose = createAndroidComposeRule<CleanChatActivity>()
    private val app get() = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
    private val documents get() = File(app.filesDir, "documents")

    private fun tell(what: String, arg: String? = null) {
        app.contentResolver.call(Uri.parse("content://${FakeDocuments.AUTHORITY}"), "test:$what", arg, Bundle.EMPTY)
    }

    private fun kept(): Set<String> = documents.list().orEmpty().toSet()

    @Before fun clean() { tell("wipe"); documents.deleteRecursively() }
    @After fun leaveClean() { tell("wipe"); documents.deleteRecursively() }

    private fun elsewhere(name: String, body: ByteArray): Uri = FakeDocuments.document("share/$name").also { uri ->
        app.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(body) }
    }

    private fun zip(vararg parts: Pair<String, String>): ByteArray = ByteArrayOutputStream().also { out ->
        ZipOutputStream(out).use { z -> parts.forEach { (n, x) -> z.putNextEntry(ZipEntry(n)); z.write(x.toByteArray()); z.closeEntry() } }
    }.toByteArray()

    private fun pdf(words: String): ByteArray = ByteArrayOutputStream().also { out ->
        val document = PdfDocument()
        val page = document.startPage(PdfDocument.PageInfo.Builder(300, 300, 1).create())
        page.canvas.drawText(words, 20f, 50f, Paint())
        document.finishPage(page); document.writeTo(out); document.close()
    }.toByteArray()

    private fun picture(format: Bitmap.CompressFormat): ByteArray = ByteArrayOutputStream().also {
        Bitmap.createBitmap(40, 30, Bitmap.Config.ARGB_8888).compress(format, 90, it)
    }.toByteArray()

    private fun types(part: String, type: String) = "[Content_Types].xml" to
        "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\"><Override PartName=\"/$part\" " +
        "ContentType=\"application/vnd.openxmlformats-officedocument.$type.main+xml\"/></Types>"
    private fun space(kind: String) = "http://schemas.openxmlformats.org/${kind}ml/2006/main"
    private val word = zip(types("word/document.xml", "wordprocessingml.document"),
        "word/document.xml" to "<w:document xmlns:w=\"${space("wordprocessing")}\"><w:p><w:r><w:t>Signed agreement</w:t></w:r></w:p></w:document>")
    private val excel = zip(types("xl/workbook.xml", "spreadsheetml.sheet"),
        "xl/workbook.xml" to "<workbook xmlns=\"${space("spreadsheet")}\" xmlns:r=\"r\"><sheets><sheet name=\"Rent\" r:id=\"rId1\"/></sheets></workbook>",
        "xl/_rels/workbook.xml.rels" to "<Relationships><Relationship Id=\"rId1\" Target=\"worksheets/sheet1.xml\"/></Relationships>",
        "xl/worksheets/sheet1.xml" to "<worksheet><row r=\"1\"><c r=\"A1\" t=\"inlineStr\"><is><t>January</t></is></c><c r=\"B1\"><v>450</v></c></row></worksheet>")
    private val slides = zip(types("ppt/presentation.xml", "presentationml.presentation"),
        "ppt/presentation.xml" to "<p:presentation xmlns:p=\"${space("presentation")}\"/>",
        "ppt/slides/slide1.xml" to "<p:sld><a:p><a:r><a:t>Opening slide</a:t></a:r></a:p></p:sld>")

    /** ATT-01, 05 to 11, 14: every kind arrives through another app and its words are really read. */
    @Test fun everyKindOfFileArrivesAndIsRead() = runBlocking {
        val cases = listOf(
            Triple("notes.txt", "ملاحظات اليوم".toByteArray(), "ملاحظات اليوم"),
            Triple("old.csv", "الاسم;المبلغ".toByteArray(java.nio.charset.Charset.forName("windows-1256")), "الاسم;المبلغ"),
            Triple("data.json", "{\"total\": 450}".toByteArray(), "\"total\": 450"),
            Triple("Contract", pdf("Lease contract"), "Lease contract"),
            Triple("letter.docx", word, "Signed agreement"), Triple("rent.xlsx", excel, "January | 450"),
            Triple("talk.pptx", slides, "Opening slide"), Triple("all.zip", zip("in/a.txt" to "inside words"), "inside words"))
        val reader = ReadDocumentNativeTool(documents)
        com.tom_roush.pdfbox.android.PDFBoxResourceLoader.init(app)
        cases.forEach { (name, body, words) ->
            val sizes = ArrayList<Pair<Long, Long?>>()
            val arrived = FilePickerHelper.receive(app, elsewhere(name, body)) { _, got, whole -> sizes += got to whole }
            assertEquals(if (name == "Contract") "Contract.pdf" else name, arrived)
            assertEquals("the progress is the real one", body.size.toLong() to body.size.toLong(), sizes.last())
            val read = JSONObject(reader.execute(JSONObject().put("filename", arrived)))
            assertTrue("$name: $read", read.optString("text").contains(words))
        }
    }

    /** ATT-02: pictures of the phone; the same name twice never overwrites the first. */
    @Test fun picturesArriveAndNeverOverwriteEachOther() {
        val png = elsewhere("photo.png", picture(Bitmap.CompressFormat.PNG))
        assertEquals("photo.png", FilePickerHelper.receive(app, png))
        assertEquals("photo-2.png", FilePickerHelper.receive(app, png))
        assertEquals("photo.jpg", FilePickerHelper.receive(app, elsewhere("photo.jpg", picture(Bitmap.CompressFormat.JPEG))))
    }

    /** ATT-19 to 22, 24: refused for the exact reason, and nothing of it stays on the phone. */
    @Test fun whatCannotBeTrustedOrReadIsRefusedAndLeavesNothing() {
        fun reason(uri: Uri) = try { FilePickerHelper.receive(app, uri); null } catch (e: FileIntake.Refused) { e.problem }
        val png = picture(Bitmap.CompressFormat.PNG)
        val expected = mapOf(
            elsewhere("app.apk", word) to FileIntake.Problem.UNSUPPORTED,
            elsewhere("old.doc", byteArrayOf(1)) to FileIntake.Problem.OLD_OFFICE,
            elsewhere("program.pdf", "MZ program".toByteArray()) to FileIntake.Problem.NOT_WHAT_IT_SAYS,
            elsewhere("cut.docx", word.copyOf(word.size / 2)) to FileIntake.Problem.DAMAGED,
            elsewhere("cut.png", png.copyOf(12)) to FileIntake.Problem.DAMAGED,
            elsewhere("cut.pdf", "%PDF-1.7\nnothing more".toByteArray()) to FileIntake.Problem.DAMAGED,
            Uri.parse("content://${app.packageName}.files/any/secret.txt") to FileIntake.Problem.UNREADABLE,
            Uri.fromFile(File(app.filesDir, "secret.txt")) to FileIntake.Problem.UNREADABLE)
        expected.forEach { (uri, problem) -> assertEquals("$uri", problem, reason(uri)) }
        val good = elsewhere("a.txt", "x".toByteArray())
        tell("offline", "1")
        assertEquals("an offline cloud app", FileIntake.Problem.UNREADABLE, reason(good))
        tell("offline", "0")
        assertEquals(emptySet<String>(), kept())
    }

    private fun share(vararg uris: Uri) {
        val many = uris.size > 1
        val intent = Intent(if (many) Intent.ACTION_SEND_MULTIPLE else Intent.ACTION_SEND, null, app, CleanChatActivity::class.java)
            .setType("*/*")
        if (many) intent.putParcelableArrayListExtra(Intent.EXTRA_STREAM, arrayListOf(*uris))
        else intent.putExtra(Intent.EXTRA_STREAM, uris.single())
        intent.clipData = ClipData.newRawUri("", uris.first())
        compose.runOnUiThread { compose.activity.startActivity(intent) }
    }

    private fun waitFor(text: String) =
        compose.waitUntil(20_000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }

    /** ATT-12: Eagle is offered by Android's share sheet for each kind, alone or together. */
    @Test fun theShareSheetOffersEagleForEveryKind() {
        val kinds = listOf("image/jpeg", "application/pdf", "text/plain", "text/csv", "application/json", "application/zip",
            "audio/ogg", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", "*/*")
        listOf(Intent.ACTION_SEND, Intent.ACTION_SEND_MULTIPLE).forEach { action -> kinds.forEach { kind ->
            val found = app.packageManager.queryIntentActivities(Intent(action).setType(kind).setPackage(app.packageName), 0)
            assertTrue("$action $kind", found.any { it.activityInfo.name == CleanChatActivity::class.java.name })
        } }
    }

    /** ATT-04, 12, 15, 18, 24: shared files wait in the message box; the one taken off leaves; the other is sent. */
    @Test fun severalSharedFilesWaitForTheOwnerAndARemovedOneLeaves() {
        useFake(FakeModelProvider.Mode.ENVELOPE_CHAT)
        share(elsewhere("first.txt", "one".toByteArray()), elsewhere("second.csv", "a,b".toByteArray()))
        waitFor("first.txt"); waitFor("second.csv")
        compose.onNodeWithText("Excel · 3 B").assertIsDisplayed()
        assertTrue("nothing is sent by itself", ChatHistoryManager.loadSessions(app).isEmpty())
        compose.onAllNodesWithContentDescription("Remove attachment")[0].performClick()
        compose.waitUntil(10_000) { "first.txt" !in kept() }
        compose.onNodeWithText("first.txt").assertDoesNotExist()
        compose.onNodeWithContentDescription("Send").performClick()
        compose.waitUntil(45_000) { ChatHistoryManager.loadSessions(app).firstOrNull()?.messages?.size == 2 }
        assertEquals(listOf("second.csv"), ChatHistoryManager.loadSessions(app).single().messages.first().attachments)
        assertEquals(setOf("second.csv"), kept())
    }

    /** ATT-16, 17: a cloud file that never comes is shown as arriving, cannot be sent half, and Stop ends it at once. */
    @Test fun stopEndsAFileThatNeverComes() {
        share(FakeDocuments.document("share/never-cloud.pdf"))
        compose.waitUntil(20_000) { compose.onAllNodesWithTag("eagle-intake").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("eagle-intake").assertIsDisplayed()
        compose.onNodeWithText("Stop").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("eagle-intake").fetchSemanticsNodes().isEmpty() }
        waitFor("Receiving the files was stopped")
        compose.onNodeWithText("never-cloud.pdf").assertDoesNotExist()
    }

    /** ATT-18, 23: an attachment that is waiting survives a turn of the phone. */
    @Test fun aWaitingFileSurvivesARebuiltScreen() {
        share(elsewhere("keep.txt", "x".toByteArray()))
        waitFor("keep.txt")
        compose.activityRule.scenario.recreate()
        waitFor("keep.txt")
        assertEquals(setOf("keep.txt"), kept())
    }

    /** ATT-03: what the camera app writes becomes an attachment; the shared copy is gone; an empty capture is nothing. */
    @Test fun aCameraPictureBecomesAnAttachmentAndLeavesNoSharedCopy() {
        val (capture, uri) = CameraCapture.newTarget(app)
        app.contentResolver.openOutputStream(uri)!!.use { it.write(picture(Bitmap.CompressFormat.JPEG)) }
        val name = CameraCapture.adopt(app, capture)
        assertEquals(setOf(name), kept())
        assertTrue(FilePickerHelper.isImage(name!!))
        assertFalse(capture.exists())
        assertEquals(null, CameraCapture.adopt(app, CameraCapture.newTarget(app).first))
    }

    /** ATT-15: before sending, a picture too says its name, its kind and its size. */
    @Test fun aWaitingPictureSaysItsNameKindAndSize() {
        val body = picture(Bitmap.CompressFormat.PNG)
        share(elsewhere("holiday.png", body))
        waitFor("holiday.png")
        compose.onNodeWithText(OutputFiles.size(body.size.toLong()), substring = true).assertIsDisplayed()
        compose.onNodeWithContentDescription("Remove attachment").performClick()
        compose.waitUntil(10_000) { kept().isEmpty() }
    }

    /** ATT-24: a recording is sent out once, with its own message; asked about again or unattended, it stays here. */
    @Test fun aRecordingIsNotSentAgainByItself() = runBlocking {
        val folder = File(app.filesDir, "documents").apply { mkdirs() }
        File(folder, "memo.mp3").writeBytes(ByteArray(10))
        val again = FilePickerHelper.preparePrompt(app, "What did it say?", "memo.mp3", attachedThisSend = false)
        assertTrue(again, again.contains("was not sent for transcription again"))
        val unattended = FilePickerHelper.preparePrompt(app, "What did it say?", "memo.mp3", attachedThisSend = true)
        assertTrue(unattended, unattended.contains("was not sent for transcription again"))
    }
}
