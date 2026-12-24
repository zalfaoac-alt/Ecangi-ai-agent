package org.ecangi.agent.iaaa.composio

import org.json.JSONArray
import org.json.JSONObject

/**
 * The same Gmail operations Eagle already asks for, answered by Google directly. It only replaces the transport: the
 * owner's approval, duplicate warning, action log and privacy masking stay where they are.
 */
internal class DirectGmail(
    private val account: DirectGmailAccount, private val mailbox: DirectMailbox,
    /** Asked once per operation; what it returns runs the last step before a send, unless a Stop came in between. */
    private val permit: () -> (() -> Boolean) -> Boolean = { { begin -> begin() } }
) {
    @Volatile private var staged: Pair<String, GmailAttachmentFiles.Snapshot>? = null
    @Volatile private var fetched: Pair<String, ByteArray>? = null

    fun supports(slug: String): Boolean = slug in actions

    fun toolkit() = ComposioClient.Toolkit("gmail", enabled = true, noAuth = false, connected = true)

    fun reviewed(slug: String): ComposioClient.Reviewed = ComposioClient.Reviewed(SESSION, slug, "gmail",
        actions.getValue(slug), if (slug in READS) ComposioGate.Tier.READ_ONLY else ComposioGate.Tier.STRICT,
        // His naming, work/personal and exclusion choices apply to this mailbox like to any other account.
        owned(account), "direct-1", false, when (slug) {
            GmailWriteIntent.REPLY_SLUG -> setOf("attachment", "thread_id", "recipient_email", "message_body")
            GmailAttachmentRequest.SLUG -> setOf("message_id", "attachment_id", "file_name")
            else -> emptySet()
        })

    fun execute(slug: String, args: JSONObject, active: () -> Unit): ComposioClient.Execution {
        owned(account)   // his choice may have changed since the review: an excluded mailbox is never touched
        // Taken before the checks: a Stop before it has already interrupted this thread, a later one ends the permit.
        val unlessStopped = permit()
        if (Thread.interrupted()) throw InterruptedException()   // stopped before it began
        active()
        return ComposioClient.Execution("completed", Detached.run { gate ->
            data(slug, args) { unlessStopped(gate::startSending) }
        })
    }

    private fun data(slug: String, args: JSONObject, startSending: () -> Boolean): JSONObject =
        when (slug) {
            GmailReadSummary.SLUG -> mailbox.list(args.optString("query").ifBlank { null },
                args.optInt("max_results", DEFAULT_LIST), args.optString("page_token").ifBlank { null }).let {
                JSONObject().put("messages", it.messages).put("nextPageToken", it.next.orEmpty())
            }
            GmailReadSummary.MESSAGE_SLUG -> mailbox.message(args.getString("message_id"))
            GmailReadSummary.THREAD_SLUG -> args.getString("thread_id").let { id ->
                val page = mailbox.thread(id)
                JSONObject().put("threadId", id).put("messages", page.messages)
                    .put("nextPageToken", page.next.orEmpty())
            }
            GmailAttachmentRequest.SLUG -> fetch(args)
            GmailWriteIntent.SEND_SLUG, GmailWriteIntent.REPLY_SLUG -> send(slug, args) {
                // Certain: nothing was sent. An account he excluded while the mail was being prepared does not send it.
                if (runCatching { owned(account) }.isFailure || !startSending())
                    throw ComposioFailure(ComposioError.PROVIDER, outcome = "failed")
            }
            else -> throw ComposioFailure(ComposioError.NOT_FOUND)
        }

    private fun fetch(args: JSONObject): JSONObject {
        val token = java.util.UUID.randomUUID().toString()
        fetched = token to mailbox.attachment(args.getString("message_id"), args.getString("attachment_id"),
            GmailAttachmentRequest.MAX_BYTES)
        return JSONObject().put(TOKEN, token)
    }

    /** The mail server only estimates an attachment's size, so the real bytes are handed over once, by token. */
    fun take(data: JSONObject?): ByteArray {
        val held = fetched
        fetched = null
        return held?.takeIf { it.first == data?.optString(TOKEN) }?.second
            ?: attachmentFail("ATTACHMENT_DATA_UNAVAILABLE")
    }

    /** The approved file never leaves the phone before the send itself. */
    fun stage(file: GmailAttachmentFiles.Snapshot): JSONObject {
        val token = java.util.UUID.randomUUID().toString()
        staged = token to file
        return JSONObject().put(TOKEN, token)
    }

    private fun send(slug: String, args: JSONObject, beforeSend: () -> Unit): JSONObject {
        val reply = slug == GmailWriteIntent.REPLY_SLUG
        val file = args.optJSONObject("attachment")?.let { wanted ->
            staged?.takeIf { it.first == wanted.optString(TOKEN) }?.second ?: attachmentFail("ATTACHMENT_UPLOAD_FAILED")
        }
        staged = null
        val people = DirectMailbox.People(listOf(args.getString("recipient_email")) +
            strings(args, "extra_recipients"), strings(args, "cc"), strings(args, "bcc"))
        mailbox.send(DirectMailbox.Outgoing(people, if (reply) null else args.getString("subject"),
            args.getString(if (reply) "message_body" else "body"), if (reply) args.getString("thread_id") else null,
            file?.let { DirectMailbox.File(it.name, it.mime, it.bytes) }), beforeSend)
        return JSONObject().put("accepted_by", "smtp.gmail.com")
    }

    private fun strings(args: JSONObject, key: String): List<String> {
        val list = args.optJSONArray(key) ?: JSONArray()
        return (0 until list.length()).map(list::getString)
    }

    companion object {
        const val SESSION = "direct-gmail"
        private const val TOKEN = "direct_token"
        private const val DEFAULT_LIST = 10
        private val READS = setOf(GmailReadSummary.SLUG, GmailReadSummary.MESSAGE_SLUG, GmailReadSummary.THREAD_SLUG)
        private val actions = mapOf(
            GmailReadSummary.SLUG to "List Gmail messages directly from Google",
            GmailReadSummary.MESSAGE_SLUG to "Open a Gmail message directly from Google",
            GmailReadSummary.THREAD_SLUG to "Read a Gmail conversation directly from Google",
            GmailAttachmentRequest.SLUG to "Get a Gmail attachment directly from Google",
            GmailWriteIntent.SEND_SLUG to "Send an email directly through Gmail, without Composio",
            GmailWriteIntent.REPLY_SLUG to "Reply to an email directly through Gmail, without Composio")
    }
}

/** The owner's rules applied to the one direct mailbox; an excluded one is not offered and not used. */
private fun owned(account: DirectGmailAccount): List<ComposioClient.Account> = AccountRules
    .visible("gmail", listOf(ComposioClient.Account(account.id, account.address)))
    .ifEmpty { throw ComposioFailure(ComposioError.NOT_FOUND) }
