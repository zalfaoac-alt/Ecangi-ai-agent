package org.ecangi.agent.cleanv2

import kotlinx.coroutines.ensureActive
import org.ecangi.agent.iaaa.NativeToolCall
import org.ecangi.agent.iaaa.ToolAuthorization
import org.json.JSONObject
import java.util.UUID
import kotlin.coroutines.coroutineContext

/** The approval for OCR/transcription is not a grant to forward its output to a second provider. */
internal object ModelAttachmentConsent {
    const val TOOL = "approve_model_attachment_text"
    const val DESTINATION = "DeepSeek (api.deepseek.com)"

    class Refused(val oversized: Boolean) : IllegalStateException("Attachment context was not sent to DeepSeek")

    suspend fun requireIfPrepared(gate: ToolAuthorization, question: String, prepared: String) {
        if (prepared == question || !prepared.startsWith("User question: ")) return
        coroutineContext.ensureActive()
        val args = JSONObject().put("destination", DESTINATION).put("content", prepared)
        val exact = args.toString()
        val call = NativeToolCall(UUID.randomUUID().toString(), TOOL, exact)
        val refusal = gate.refusalCode(call, args)
        coroutineContext.ensureActive()
        if (refusal != null || args.toString() != exact)
            throw Refused(refusal == "APPROVAL_PREVIEW_TOO_LARGE")
    }
}
