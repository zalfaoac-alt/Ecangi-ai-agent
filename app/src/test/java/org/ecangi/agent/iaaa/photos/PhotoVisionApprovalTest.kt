package org.ecangi.agent.iaaa.photos

import kotlinx.coroutines.async
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.ecangi.agent.cleanv2.SessionToolApproval
import org.ecangi.agent.iaaa.NativeToolCall
import org.ecangi.agent.iaaa.ToolAuthorization
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.util.Base64

class PhotoVisionApprovalTest {
    private fun photo(bytes: ByteArray = byteArrayOf(3, 4, 5)) = PhotoVisionApproval.Photo(42, "garden.jpg", "Fixture", bytes)

    @Test fun actualApprovalNamesDestinationAndDenialSendsNothing() = runBlocking {
        val ui = SessionToolApproval()
        val result = async { PhotoVisionApproval(ui).send(listOf(photo()), "Describe the fixture.", { false }) { error("must not send") } }
        val dialog = ui.pending.filterNotNull().first()
        assertEquals(PhotoVisionApproval.DESTINATION, dialog.target)
        assertTrue(dialog.preview.contains("garden.jpg"))
        assertTrue(dialog.preview.contains("Describe the fixture."))
        ui.decide(dialog.id, false)
        assertNull(result.await())
    }

    @Test fun approvalSendsTheSnapshotNotChangedBytes() = runBlocking {
        val ui = SessionToolApproval()
        val original = byteArrayOf(3, 4, 5)
        val result = async { PhotoVisionApproval(ui).send(listOf(photo(original)), "Fixture", { false }) { it } }
        val dialog = ui.pending.filterNotNull().first()
        original[0] = 99
        ui.decide(dialog.id, true)
        val body = JSONObject(requireNotNull(result.await()))
        val image = body.getJSONArray("contents").getJSONObject(0).getJSONArray("parts").getJSONObject(1)
            .getJSONObject("inline_data").getString("data")
        assertArrayEquals(byteArrayOf(3, 4, 5), Base64.getDecoder().decode(image))
    }

    @Test fun attachmentApprovalBindsExactBytesDestinationAndArtifactAndNeverReusesDenial() = runBlocking {
        val ui = SessionToolApproval()
        val upload = PhotoVisionApproval(ui)
        val body = """{"contents":[{"role":"user","parts":[{"text":"Transcribe the fixture"},{"inline_data":{"mime_type":"audio/ogg","data":"AQID"}}]}]}"""
        val sent = mutableListOf<String>()
        suspend fun upload() = upload.sendAttachment("fixture.opus", "audio/ogg", body, { false }) { sent += it; "ok" }
        val first = async { upload() }
        val denied = ui.pending.filterNotNull().first()
        assertEquals(PhotoVisionApproval.ATTACHMENT_TOOL, denied.tool)
        assertEquals(PhotoVisionApproval.DESTINATION, denied.target)
        assertTrue(denied.preview.contains("fixture.opus"))
        assertTrue(denied.preview.contains("audio/ogg"))
        assertTrue(denied.preview.contains("Transcribe the fixture"))
        val hash = java.security.MessageDigest.getInstance("SHA-256").digest(body.toByteArray())
            .joinToString("") { "%02x".format(it) }
        assertTrue(denied.preview.contains(hash))
        assertFalse(denied.preview.contains("AQID"))
        ui.decide(denied.id, false)
        assertNull(first.await())
        assertTrue(sent.isEmpty())
        val second = async { upload() }
        val approved = ui.pending.filterNotNull().first()
        ui.decide(denied.id, true)
        assertFalse(second.isCompleted)
        ui.decide(approved.id, true)
        assertEquals("ok", second.await())
        assertEquals(listOf(body), sent)
    }

    @Test fun changedApprovalOrStopBeforeDispatchSendsNothing() = runBlocking {
        var stopped = false
        for (mutate in listOf(false, true)) {
            stopped = false
            val auth = object : ToolAuthorization {
                override suspend fun approved(call: NativeToolCall, arguments: JSONObject): Boolean {
                    if (mutate) arguments.put("prompt", "anything else") else stopped = true
                    return true
                }
            }
            assertNull(PhotoVisionApproval(auth).send(listOf(photo()), "Fixture", { stopped }) { error("must not send") })
        }
    }
}
