package org.ecangi.agent.iaaa.composio

import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class GmailAttachmentRequestTest {
    private val request = GmailAttachmentRequest("read", "message_fixture", "note.txt")
    private fun message(parts: String) = JSONObject("""{"id":"message_fixture","payload":{"parts":$parts}}""")

    @Test fun exactMessageAndUniqueNestedFilenameBindPrivateProviderReference() {
        val part = request.select(message("""[{"parts":[{"filename":"note.txt","mimeType":"text/plain","body":{"size":3,"attachmentId":"private_fixture"}}]}]"""))
        assertEquals(3, part.size)
        assertEquals("private_fixture", part.providerArguments("message_fixture",
            setOf("message_id", "attachment_id", "file_name")).getString("attachment_id"))
        assertFalse(part.toString().contains("private_fixture"))
        assertNull(GmailAttachmentRequest.parse(JSONObject("""{"operation":"read","message_id":"message_fixture","filename":"note.txt","attachment_id":"private_fixture"}""")))
    }

    @Test fun duplicateFilenameAndMismatchedMessageAreRejected() {
        val row = """{"filename":"note.txt","body":{"size":3,"attachmentId":"private_fixture"}}"""
        assertEquals("ATTACHMENT_AMBIGUOUS", assertThrows(GmailAttachmentFailure::class.java) {
            request.select(message("[$row,$row]"))
        }.code)
        assertEquals("ATTACHMENT_MESSAGE_MISMATCH", assertThrows(GmailAttachmentFailure::class.java) {
            request.select(message("[$row]").put("id", "other_fixture"))
        }.code)
    }

    @Test fun inlineBase64IsBoundToDeclaredSizeAndUnsafeNamesAreRefused() {
        val part = request.select(message("""[{"filename":"note.txt","body":{"size":3,"data":"YWJj"}}]"""))
        assertArrayEquals("abc".toByteArray(), part.inline)
        assertThrows(GmailAttachmentFailure::class.java) { GmailAttachmentRequest.decode("YWJj", 2) }
        assertFalse(GmailAttachmentRequest.safeName("../note.txt"))
        assertFalse(GmailAttachmentRequest.safeName("a\\b.txt"))
        assertFalse(GmailAttachmentRequest.safeName("a\u202eb.txt"))
    }

    @Test fun catalogSchemaDriftFailsClosedWithoutGuessingAttachmentIdField() {
        val part = request.select(message("""[{"filename":"note.txt","body":{"size":3,"attachmentId":"private_fixture"}}]"""))
        assertEquals("ATTACHMENT_SCHEMA_UNAVAILABLE", assertThrows(GmailAttachmentFailure::class.java) {
            part.providerArguments("message_fixture", setOf("message_id"))
        }.code)
    }
}
