package org.ecangi.agent.e2e

import android.content.ContentUris
import android.os.Build
import android.provider.MediaStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.composio.GmailAttachmentFiles
import org.ecangi.agent.iaaa.composio.GmailAttachmentRequest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

/** Local synthetic data only; neither Gmail nor Composio is contacted. */
@RunWith(AndroidJUnit4::class)
class GmailAttachmentsAndroidTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext

    @Test fun attachmentReadUsesActualDocumentReader() = runBlocking<Unit> {
        val expected = "مرحبا بالعالم\nInvoice 123"
        val receipt = GmailAttachmentFiles.forApp(app).complete(
            GmailAttachmentRequest("read", "message_fixture", "note.txt"),
            "text/plain", expected.toByteArray(Charsets.UTF_8)) { false }
        assertEquals(expected, receipt.getString("untrusted_text").trimEnd())
        assertFalse(receipt.getBoolean("text_truncated"))
    }

    @Test fun savedAttachmentIsPublishedInDownloadsAndCanBeReadBack() = runBlocking<Unit> {
        assumeTrue(Build.VERSION.SDK_INT >= 29)
        val name = "eagle-gmail-test-" + UUID.randomUUID() + ".txt"
        val bytes = "synthetic fixture".toByteArray()
        val resolver = app.contentResolver
        val collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI
        val idColumn = MediaStore.MediaColumns._ID
        val nameColumn = MediaStore.MediaColumns.DISPLAY_NAME
        val pendingColumn = MediaStore.MediaColumns.IS_PENDING
        val receipt = GmailAttachmentFiles.forApp(app).complete(
            GmailAttachmentRequest("save", "message_fixture", name), "text/plain", bytes) { false }
        val actual = receipt.getString("filename")
        val uri = resolver.query(collection, arrayOf(idColumn, pendingColumn), "$nameColumn = ?", arrayOf(actual), null)
            ?.use { cursor ->
                check(cursor.moveToFirst())
                assertEquals(0, cursor.getInt(1))
                ContentUris.withAppendedId(collection, cursor.getLong(0))
            } ?: error("Saved download missing")
        try {
            assertTrue(receipt.getBoolean("saved"))
            assertTrue(receipt.getBoolean("readBack"))
            assertArrayEquals(bytes, resolver.openInputStream(uri)!!.use { it.readBytes() })
        } finally { resolver.delete(uri, null, null) }
    }
}
