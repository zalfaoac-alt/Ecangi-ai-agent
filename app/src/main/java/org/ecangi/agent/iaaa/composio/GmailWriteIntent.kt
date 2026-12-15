package org.ecangi.agent.iaaa.composio

import org.ecangi.agent.iaaa.NativeToolCall
import org.ecangi.agent.iaaa.ToolDefinition
import org.json.JSONObject

/** Plain-text mail proposals have no execution authority. All writes route to the existing Composio gate. */
internal object GmailWriteIntent {
    const val SEND = "gmail_send"
    const val REPLY = "gmail_reply"
    const val SEND_SLUG = "GMAIL_SEND_EMAIL"
    const val REPLY_SLUG = "GMAIL_REPLY_TO_THREAD"
    val names = setOf(SEND, REPLY)
    val definitions = listOf(
        ToolDefinition(SEND,
            "Propose a new plain-text Gmail email only when the owner requests sending; every send requires a fresh exact approval.",
            JSONObject("""{"type":"object","properties":{"recipient_email":{"type":"string"},"subject":{"type":"string"},"body":{"type":"string"}},"required":["recipient_email","subject","body"],"additionalProperties":false}""")),
        ToolDefinition(REPLY,
            "Propose a reply in the exact observed Gmail thread to an explicitly identified recipient. Never invent the thread or recipient. Every reply needs fresh approval. To attach an owner-imported phone file, use its exact relative attachment_filename (never a URL or storage key).",
            JSONObject("""{"type":"object","properties":{"thread_id":{"type":"string"},"recipient_email":{"type":"string"},"message_body":{"type":"string"},"attachment_filename":{"type":"string"}},"required":["thread_id","recipient_email","message_body"],"additionalProperties":false}"""))
    )
    private val address = Regex("""[^\s@<>,;]+@[^\s@<>,;]+\.[^\s@<>,;]+""")
    fun map(call: NativeToolCall): NativeToolCall? {
        if (call.name !in names) return null
        val args = runCatching { JSONObject(call.arguments) }.getOrNull() ?: return null
        val expected = if (call.name == SEND) setOf("recipient_email", "subject", "body")
            else setOf("recipient_email", "thread_id",
                "message_body") + if (args.has("attachment_filename")) setOf("attachment_filename") else emptySet()
        if (args.keys().asSequence().toSet() != expected || args.toString().length > MAX_REQUEST_CHARS) return null
        val email = args.opt("recipient_email") as? String ?: return null
        if (email.length > MAX_EMAIL_CHARS || !address.matches(email) || email.any { it.isISOControl() }) return null
        val body = args.opt(if (call.name == SEND) "body" else "message_body") as? String ?: return null
        if (body.isBlank() || body.any { it.isISOControl() && it !in listOf('\n', '\t') }) return null
        if (call.name == SEND) {
            val subject = args.opt("subject") as? String ?: return null
            if (subject.any { it.isISOControl() }) return null
        } else {
            val thread = args.opt("thread_id") as? String ?: return null
            if (!thread.matches(Regex("[A-Za-z0-9_-]{6,64}"))) return null
            if (args.has("attachment_filename")) {
                val source = args.opt("attachment_filename") as? String ?: return null
                if (source.startsWith('/') || source.substringBeforeLast('/', "") !in setOf("", "created",
                    "agent_outputs") ||
                    !GmailAttachmentRequest.safeName(source.substringAfterLast('/'))) return null
            }
        }
        val slug = if (call.name == SEND) SEND_SLUG else REPLY_SLUG
        return NativeToolCall(call.id, ComposioExecutionTool.NAME,
            JSONObject().put("tool_slug", slug).put("arguments", args).toString())
    }
}

private const val MAX_REQUEST_CHARS = 8000
private const val MAX_EMAIL_CHARS = 320
