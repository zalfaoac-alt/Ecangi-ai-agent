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
            "Propose a new plain-text Gmail email only when the owner requests sending; " +
                "every send requires a fresh exact approval.",
            JSONObject("""{"type":"object","properties":{"recipient_email":{"type":"string"},""" +
                """"subject":{"type":"string"},"body":{"type":"string"},""" + RECIPIENT_LISTS + "},"+
                """"required":["recipient_email","subject","body"],"additionalProperties":false}""")),
        ToolDefinition(REPLY,
            "Propose a reply in the exact observed Gmail thread to an explicitly identified recipient. " +
                "Never invent the thread or recipient. Every reply needs fresh approval. " +
                "To attach an owner-imported phone file, use its exact relative attachment_filename " +
                "(never a URL or storage key).",
            JSONObject("""{"type":"object","properties":{"thread_id":{"type":"string"},""" +
                """"recipient_email":{"type":"string"},"message_body":{"type":"string"},""" +
                """"attachment_filename":{"type":"string"},""" + RECIPIENT_LISTS + "},"+
                """"required":["thread_id","recipient_email","message_body"],"additionalProperties":false}"""))
    )
    private val address = Regex("""[^\s@<>,;]+@[^\s@<>,;]+\.[^\s@<>,;]+""")
    private val threadPattern = Regex("[A-Za-z0-9_-]{6,64}")
    private val attachmentFolders = setOf("", "created", "agent_outputs")

    fun map(call: NativeToolCall): NativeToolCall? {
        val parsed = if (call.name in names) runCatching { JSONObject(call.arguments) }.getOrNull() else null
        return parsed?.takeIf { commonValid(call.name, it) && specificValid(call.name, it) }?.let { args ->
            val slug = if (call.name == SEND) SEND_SLUG else REPLY_SLUG
            NativeToolCall(call.id, ComposioExecutionTool.NAME,
                JSONObject().put("tool_slug", slug).put("arguments", args).toString())
        }
    }

    private fun commonValid(name: String, args: JSONObject): Boolean =
        sameKeys(name, args) && (args.opt("recipient_email") as? String)?.let(::emailOk) == true &&
            validLists(args) && validBody(name, args)

    private fun specificValid(name: String, args: JSONObject): Boolean =
        if (name == SEND) (args.opt("subject") as? String)?.none { it.isISOControl() } == true
        else validThread(args) && validAttachment(args)

    private fun sameKeys(name: String, args: JSONObject): Boolean {
        val base = if (name == SEND) setOf("recipient_email", "subject", "body")
            else setOf("recipient_email", "thread_id",
                "message_body") + if (args.has("attachment_filename")) setOf("attachment_filename") else emptySet()
        val expected = base + LIST_KEYS.filter(args::has)
        return args.keys().asSequence().toSet() == expected && args.toString().length <= MAX_REQUEST_CHARS
    }

    private fun emailOk(email: String): Boolean =
        email.length <= MAX_EMAIL_CHARS && address.matches(email) && email.none { it.isISOControl() }

    /** Optional extra To, Cc and Bcc lists: each a short array of valid addresses. */
    private fun validLists(args: JSONObject): Boolean = LIST_KEYS.all { key ->
        !args.has(key) || args.optJSONArray(key)?.let { list ->
            list.length() in 1..MAX_RECIPIENTS &&
                (0 until list.length()).all { (list.opt(it) as? String)?.let(::emailOk) == true }
        } == true
    }

    private fun validBody(name: String, args: JSONObject): Boolean {
        val body = args.opt(if (name == SEND) "body" else "message_body") as? String ?: return false
        return body.isNotBlank() && body.none { it.isISOControl() && it !in listOf('\n', '\t') }
    }

    private fun validThread(args: JSONObject): Boolean =
        (args.opt("thread_id") as? String)?.matches(threadPattern) == true

    private fun validAttachment(args: JSONObject): Boolean =
        !args.has("attachment_filename") || args.opt("attachment_filename").let { it is String && safePath(it) }

    private fun safePath(source: String): Boolean = !source.startsWith('/') &&
        source.substringBeforeLast('/', "") in attachmentFolders &&
        GmailAttachmentRequest.safeName(source.substringAfterLast('/'))
}

private const val MAX_REQUEST_CHARS = 8000
private const val MAX_EMAIL_CHARS = 320
private const val MAX_RECIPIENTS = 10
private val LIST_KEYS = listOf("extra_recipients", "cc", "bcc")
private const val RECIPIENT_LISTS = """"extra_recipients":{"type":"array","items":{"type":"string"}},""" +
    """"cc":{"type":"array","items":{"type":"string"}},"bcc":{"type":"array","items":{"type":"string"}}"""
