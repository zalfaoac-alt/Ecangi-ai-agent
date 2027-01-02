package org.ecangi.agent.iaaa.photos

import kotlinx.coroutines.async
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.ecangi.agent.cleanv2.SessionToolApproval
import org.ecangi.agent.iaaa.NativeToolCall
import org.ecangi.agent.iaaa.ToolAuthorization
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class PhotoVisionApprovalTest {
    private fun photo(bytes: ByteArray = byteArrayOf(3, 4, 5)) =
        PhotoVisionApproval.Photo(42, "garden.jpg", "Fixture", bytes)

    @Test fun actualApprovalNamesDestinationAndDenialSendsNothing() = runBlocking {
        val ui = SessionToolApproval()
        val result = async { PhotoVisionApproval(ui).send(listOf(photo()), "Describe the fixture.", { false }) {
            error("must not send") } }
        val dialog = ui.pending.filterNotNull().first()
        assertEquals(PhotoVisionApproval.DESTINATION, dialog.target)
        assertTrue(dialog.preview.contains("garden.jpg"))
        assertTrue(dialog.preview.contains("Describe the fixture."))
        listOf("{", "SHA", "[unreadable]", "42").forEach {
            assertFalse("the window speaks plainly: $it", it in dialog.preview) }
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

    @Test fun aLongPhotoIsSentInAllItsPieces() = runBlocking {
        val ui = SessionToolApproval()
        val long = PhotoVisionApproval.Photo(7, "long.png", "", byteArrayOf(1), listOf(byteArrayOf(2), byteArrayOf(3)))
        val result = async { PhotoVisionApproval(ui).send(listOf(long), "Fixture", { false }) { it } }
        ui.decide(ui.pending.filterNotNull().first().id, true)
        assertEquals(3, Regex("inline_data").findAll(requireNotNull(result.await())).count())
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
            assertNull(PhotoVisionApproval(auth).send(listOf(photo()), "Fixture", { stopped }) {
                error("must not send") })
        }
    }
}
