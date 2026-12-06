package org.ecangi.agent.iaaa.photos

import kotlinx.coroutines.ensureActive
import org.ecangi.agent.iaaa.NativeToolCall
import org.ecangi.agent.iaaa.ToolAuthorization
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.util.Base64
import java.util.UUID
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext

/** Only a foreground request with an approval UI supplies this capability. */
internal class PhotoVisionApproval(private val authorization: ToolAuthorization) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<PhotoVisionApproval> {
        const val TOOL = "approve_photo_vision_upload"
        const val ATTACHMENT_TOOL = "approve_attachment_vision_upload"
        const val DESTINATION = "Google Gemini (generativelanguage.googleapis.com)"
    }

    data class Photo(val id: Long, val name: String, val album: String, val jpeg: ByteArray)
    private fun digest(text: String) = MessageDigest.getInstance("SHA-256")
        .digest(text.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

    /** The approved descriptor and provider body derive from the same immutable, in-memory snapshot. */
    suspend fun send(
        photos: List<Photo>, question: String, stopped: () -> Boolean, transmit: suspend (String) -> String
    ): String? {
        coroutineContext.ensureActive()
        if (stopped()) return null
        require(photos.size in 1..4 && photos.map { it.id }.distinct().size == photos.size)
        require(question.length <= 1000 && photos.all { it.jpeg.isNotEmpty() })
        val prompt = "Look at these photos carefully. Do not invent details; say when unsure. Question: $question"
        val parts = JSONArray().put(JSONObject().put("text", prompt))
        photos.forEach { photo ->
            parts.put(JSONObject().put("inline_data", JSONObject().put("mime_type", "image/jpeg")
                .put("data", Base64.getEncoder().encodeToString(photo.jpeg))))
        }
        val body = JSONObject().put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", parts))).toString()
        val preview = JSONObject()
            .put("destination", DESTINATION)
            .put("photos", JSONArray().apply { photos.forEach { put(JSONObject().put("id", it.id).put("name", it.name).put("album", it.album)) } })
            .put("prompt", prompt)
        return dispatch(TOOL, preview, body, stopped, transmit)
    }

    /** Image/PDF/audio attachment processing uses the same permission and approved-body binding. */
    suspend fun sendAttachment(
        name: String, type: String, body: String, stopped: () -> Boolean, transmit: suspend (String) -> String
    ): String? {
        val prompt = JSONObject(body).getJSONArray("contents").getJSONObject(0)
            .getJSONArray("parts").getJSONObject(0).getString("text")
        val preview = JSONObject().put("destination", DESTINATION).put("attachment", name)
            .put("format", type).put("prompt", prompt)
        return dispatch(ATTACHMENT_TOOL, preview, body, stopped, transmit)
    }

    private suspend fun dispatch(
        tool: String, preview: JSONObject, body: String, stopped: () -> Boolean, transmit: suspend (String) -> String
    ): String? {
        coroutineContext.ensureActive()
        if (stopped()) return null
        preview.put("payload_sha256", digest(body))
        val exact = preview.toString()
        if (!authorization.approved(NativeToolCall(UUID.randomUUID().toString(), tool, exact), preview)) return null
        coroutineContext.ensureActive()
        if (stopped() || preview.toString() != exact) return null
        return transmit(body)
    }
}

/** Refusal is not a provider outage and no payload was transmitted. */
internal class AttachmentTransferDenied : IllegalStateException("No approval to send the attachment.")
