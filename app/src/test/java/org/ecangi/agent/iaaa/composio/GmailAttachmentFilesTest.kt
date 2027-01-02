package org.ecangi.agent.iaaa.composio

import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class GmailAttachmentFilesTest {
    @Test fun uploadSnapshotIsImmutableWithRespectToLaterPhoneFileChanges() {
        val dir = Files.createTempDirectory("gmail-snapshot-test").toFile()
        try {
            val source = File(dir, "note.txt").apply { writeText("approved") }
            val files = GmailAttachmentFiles(dir, dir, dir, { _, _ -> error("unused") }, { _, _, _,
                _ -> error("unused") })
            val snapshot = files.snapshot("note.txt")
            source.writeText("changed")
            assertEquals("approved", snapshot.bytes.toString(Charsets.UTF_8))
            assertEquals(64, snapshot.sha256.length)
            assertFalse(snapshot.preview().toString().contains("approved"))
            val shown = org.ecangi.agent.cleanv2.speaking("ar") { snapshot.words(direct = true) }
            assertEquals("الملف المرفق: note.txt (8 B)\nيُرسَل مباشرة عبر Gmail.", shown)
            assertFalse(org.ecangi.agent.cleanv2.speaking("en") { snapshot.words(direct = false) } .contains(
                snapshot.sha256))
            assertThrows(GmailAttachmentFailure::class.java) { files.snapshot("../note.txt") }
        } finally { dir.deleteRecursively() }
    }

    @Test fun readUsesExistingReaderCallbackAndDeletesPrivateTemporaryCopy() = runBlocking {
        val dir = Files.createTempDirectory("gmail-reader-test").toFile()
        try {
            val files = GmailAttachmentFiles(dir, dir, dir, { root, name ->
                assertEquals("secret text", File(root, name).readText())
                JSONObject().put("status", "ok").put("text", "extracted text").toString()
            }, { _, _, _, _ -> error("unused") })
            val result = files.complete(GmailAttachmentRequest("read", "message_fixture", "note.txt"),
                "text/plain", "secret text".toByteArray()) { false }
            assertEquals("extracted text", result.getString("untrusted_text"))
            assertFalse(result.toString().contains("secret text"))
            assertTrue(dir.list().orEmpty().isEmpty())
        } finally { dir.deleteRecursively() }
    }

    @Test fun savingReturnsOnlyVerifiedMetadataAndStopPreventsSaver() = runBlocking {
        val dir = Files.createTempDirectory("gmail-save-test").toFile()
        try {
            var saves = 0
            val files = GmailAttachmentFiles(dir, dir, dir, { _, _ -> error("unused") }, { name, _, bytes, active ->
                active()
                assertArrayEquals(byteArrayOf(1, 2, 3), bytes)
                saves++
                name
            })
            val request = GmailAttachmentRequest("save", "message_fixture", "note.txt")
            val result = files.complete(request, "text/plain", byteArrayOf(1, 2, 3)) { false }
            assertTrue(result.getBoolean("readBack"))
            assertEquals("Downloads", result.getString("destination"))
            try { files.complete(request, "text/plain", byteArrayOf(1, 2, 3)) { true }; fail("Stop ignored") }
            catch (_: kotlinx.coroutines.CancellationException) { }
            assertEquals(1, saves)
        } finally { dir.deleteRecursively() }
    }

    /** PRC-18: the photo that leaves by mail carries no place; the one on his phone stays as it is. */
    @Test fun aSentPhotoLosesItsPlaceAndTheFileOnThePhoneKeepsIt() {
        val dir = Files.createTempDirectory("gmail-photo-test").toFile()
        try {
            val picture = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xDA.toByte(), 1, 2, 3,
                0xFF.toByte(), 0xD9.toByte())
            val note = "Exif\u0000\u0000GPS 33.89".toByteArray(Charsets.ISO_8859_1)
            val whole = picture.copyOf(2) + byteArrayOf(0xFF.toByte(), 0xE1.toByte(), 0, (note.size + 2).toByte()) +
                note + picture.drop(2)
            val source = File(dir, "p.jpg").apply { writeBytes(whole) }
            val sent = GmailAttachmentFiles(dir, dir, dir, { _, _ -> error("unused") },
                { _, _, _, _ -> error("unused") }).snapshot("p.jpg")
            assertFalse("GPS" in String(sent.bytes, Charsets.ISO_8859_1))
            assertArrayEquals(picture, sent.bytes)
            assertArrayEquals(whole, source.readBytes())
        } finally { dir.deleteRecursively() }
    }
}
