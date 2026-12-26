package org.ecangi.agent.iaaa.photos

import org.ecangi.agent.cleanv2.VisionReading
import org.ecangi.agent.cleanv2.tr
import kotlinx.coroutines.ensureActive
import org.ecangi.agent.iaaa.NativeToolCall
import org.ecangi.agent.iaaa.ToolAuthorization
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.util.UUID
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext

/** Only a foreground request with an approval UI supplies this capability. */
internal class PhotoVisionApproval(private val authorization: ToolAuthorization) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<PhotoVisionApproval> {
        const val MAX_QUESTION = 4000
        const val TOOL = "approve_photo_vision_upload"
        const val DESTINATION = "Google Gemini (generativelanguage.googleapis.com)"

        /** What leaves the phone, in his words: which photos, and what is asked about them. */
        fun words(preview: JSONObject): String {
            val photos = preview.getJSONArray("photos")
            val names = (0 until photos.length()).map { photos.getJSONObject(it) }.joinToString("\n") {
                "• " + it.optString("name") + it.optString("album").let { album -> if (album.isBlank()) "" else " ($album)" } }
            return tr("إرسال صور خاصة للتحليل") + "\n" + names + "\n\n" + tr("السؤال: %s", preview.optString("question"))
        }
    }

    data class Photo(val id: Long, val name: String, val album: String, val jpeg: ByteArray,
                     val rest: List<ByteArray> = emptyList())
    private fun digest(text: String) = MessageDigest.getInstance("SHA-256")
        .digest(text.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

    /** The approved descriptor and provider body derive from the same immutable, in-memory snapshot. */
    suspend fun send(
        photos: List<Photo>, question: String, stopped: () -> Boolean, transmit: suspend (String) -> String
    ): String? {
        coroutineContext.ensureActive()
        if (stopped()) return null
        require(photos.size in 1..4 && photos.map { it.id }.distinct().size == photos.size)
        require(question.length <= MAX_QUESTION && photos.all { it.jpeg.isNotEmpty() && it.rest.none { part -> part.isEmpty() } })
        val prompt = "Look at these photos carefully. Do not invent details; say when unsure. " +
            VisionReading.READING_RULE + (if (photos.size > 1) "Compare the pictures by number. " else "") + "Question: $question"
        val parts = JSONArray().put(JSONObject().put("text", prompt))
        // Numbered, without the names of his private photos.
        VisionReading.pictures(photos.map { VisionReading.Shot("", listOf(it.jpeg) + it.rest) }).forEach(parts::put)
        val body = JSONObject().put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", parts))).toString()
        val preview = JSONObject()
            .put("destination", DESTINATION)
            .put("photos", JSONArray().apply { photos.forEach { put(JSONObject().put("id", it.id).put("name", it.name).put("album", it.album)) } })
            .put("prompt", prompt).put("question", question)
            .put("payload_sha256", digest(body))
        val exact = preview.toString()
        if (!authorization.approved(NativeToolCall(UUID.randomUUID().toString(), TOOL, exact), preview)) return null
        coroutineContext.ensureActive()
        if (stopped() || preview.toString() != exact) return null
        return transmit(body)
    }
}
