package org.ecangi.agent.iaaa.tools

import java.io.File
import java.security.MessageDigest
import java.util.UUID
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.ensureActive
import org.ecangi.agent.iaaa.NativeToolCall
import org.ecangi.agent.iaaa.ToolAuthorization
import org.ecangi.agent.iaaa.phone.PhoneIntents
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.json.JSONObject

/** This capability is supplied only by a foreground turn with its own approval UI. */
internal class PdfVisionConsent(private val authorization: ToolAuthorization) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<PdfVisionConsent> {
        const val TOOL = "approve_pdf_vision_upload"
        const val SERVICE = "Google Gemini OCR"
        const val MAX_BYTES = 20 * 1024 * 1024
        suspend fun attended(): Boolean = coroutineContext[PhoneIntents.UnattendedKey] == null &&
            !coroutineContext[PhoneIntents.Owner]?.text.isNullOrBlank() && !ScreenPolicy.stopped.get()
    }

    suspend fun approve(name: String, pages: Int, snapshot: File): Boolean {
        if (!attended()) return false
        val digest = MessageDigest.getInstance("SHA-256").digest(snapshot.readBytes())
            .joinToString("") { "%02x".format(it) }
        val args = JSONObject().put("file", name).put("page_count", pages)
            .put("destination", SERVICE).put("sha256", digest)
        val exact = args.toString()
        val accepted = authorization.approved(NativeToolCall(UUID.randomUUID().toString(), TOOL, exact), args)
        coroutineContext.ensureActive()
        return accepted && attended() && args.toString() == exact
    }

    class Withheld : Exception()
}
