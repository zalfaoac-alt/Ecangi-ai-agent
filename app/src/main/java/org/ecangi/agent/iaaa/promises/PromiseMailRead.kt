package org.ecangi.agent.iaaa.promises

import java.time.Instant
import java.time.format.DateTimeParseException
import org.ecangi.agent.iaaa.composio.GmailPrivacyMask
import org.ecangi.agent.iaaa.deepmemory.BackupSecretValues
import org.json.JSONArray
import org.json.JSONObject
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/** Only the owner-tapped scanner installs this context. Ordinary tool receipts retain their existing fields. */
internal object PromiseMailRead : AbstractCoroutineContextElement(PromiseMailRead.Key) {
    object Key : CoroutineContext.Key<PromiseMailRead>

    private val systemSender = Regex("(?i)^(?:no[-_.]?reply|do[-_.]?not[-_.]?reply|mailer-daemon)@")

    private const val BODY_LIMIT = 6_000
    private const val HEADER_LIMIT = 200

    fun project(out: JSONObject, raw: JSONObject, header: (String) -> String?) {
        val body = (raw.opt("messageText") as? String) ?: (raw.opt("message_text") as? String)
        val masked = body?.takeIf { it.length <= BODY_LIMIT }?.let(::maskText)
        out.put("untrusted_body", masked?.takeIf { it.length <= BODY_LIMIT })
            .put("body_unavailable", body == null)
            .put("body_truncated", (body?.length ?: 0) > BODY_LIMIT || (masked?.length ?: 0) > BODY_LIMIT)
            .put("promise_identity", identities(raw, header))
            .put("promise_message_time", receivedTime(raw)?.toString())
    }

    internal fun maskText(value: String): String = BackupSecretValues.text(GmailPrivacyMask.maskUnicode(value))

    private fun receivedTime(raw: JSONObject): Instant? {
        val epoch = raw.opt("internalDate")?.toString()?.toLongOrNull()
        if (epoch != null) return Instant.ofEpochMilli(epoch)
        return (raw.opt("messageTimestamp") as? String)?.let(::parseInstant)
    }

    private fun parseInstant(value: String): Instant? = try {
        Instant.parse(value)
    } catch (_: DateTimeParseException) {
        null
    }

    fun identities(raw: JSONObject, header: (String) -> String?): JSONObject {
        val entries = raw.optJSONObject("payload")?.optJSONArray("headers") ?: raw.optJSONArray("headers")
        val author = structuredMailbox(entries, "From")
        val recipient = structuredMailbox(entries, "To")
        val from = selectMailbox(author) { header("From") ?: raw.optString("from").ifBlank { raw.optString("sender") } }
        // Without an unambiguous structured author, a recipient alone cannot distinguish self-mail.
        val to = if (author == MailboxHeader.Ambiguous) null
        else selectMailbox(recipient) { header("To") ?: raw.optString("to") }
        val auto = header("Auto-Submitted")?.trim()?.let { it.isNotEmpty() && !it.equals("no", true) } == true
        val bulk = header("Precedence")?.trim()?.lowercase() in setOf("bulk", "list", "junk")
        val source = from?.optString("address")
        val self = source != null && source.equals(to?.optString("address"), ignoreCase = true)
        return JSONObject().put("from", from).put("to", to).put("self_mail", self).put("automated",
            auto || bulk || !header("List-Unsubscribe").isNullOrBlank() ||
                systemSender.containsMatchIn(from?.optString("address").orEmpty()))
    }

    private sealed interface MailboxHeader {
        data object Missing : MailboxHeader
        data object Ambiguous : MailboxHeader
        class Single(val party: JSONObject) : MailboxHeader
    }

    private fun structuredMailbox(headers: JSONArray?, name: String): MailboxHeader = when {
        headers == null -> MailboxHeader.Missing
        headers.length() > HEADER_LIMIT -> MailboxHeader.Ambiguous
        else -> matchingMailbox(headers, name)
    }

    private fun matchingMailbox(headers: JSONArray, name: String): MailboxHeader {
        val matching = (0 until headers.length()).asSequence().mapNotNull(headers::optJSONObject)
            .filter { it.optString("name").equals(name, ignoreCase = true) }.take(2).toList()
        return when (matching.size) {
            0 -> MailboxHeader.Missing
            1 -> (matching.single().opt("value") as? String)?.let(PromiseMailboxAddress::parse)?.let { MailboxHeader.Single(it) }
                ?: MailboxHeader.Ambiguous
            else -> MailboxHeader.Ambiguous
        }
    }

    private fun selectMailbox(header: MailboxHeader, fallback: () -> String): JSONObject? = when (header) {
        MailboxHeader.Missing -> PromiseMailboxAddress.parse(fallback())
        MailboxHeader.Ambiguous -> null
        is MailboxHeader.Single -> header.party
    }

}
