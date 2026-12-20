package org.ecangi.agent.iaaa.promises

import java.time.Instant
import java.time.format.DateTimeParseException
import org.ecangi.agent.iaaa.composio.GmailPrivacyMask
import org.ecangi.agent.iaaa.deepmemory.BackupSecretValues
import org.json.JSONObject
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/** Only the owner-tapped scanner installs this context. Ordinary tool receipts retain their existing fields. */
internal object PromiseMailRead : AbstractCoroutineContextElement(PromiseMailRead.Key) {
    object Key : CoroutineContext.Key<PromiseMailRead>

    private val email = Regex("[A-Za-z0-9.!#$%&'*+/=?^_`{|}~-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}")
    private val systemSender = Regex("(?i)^(?:no[-_.]?reply|do[-_.]?not[-_.]?reply|mailer-daemon)@")

    private const val BODY_LIMIT = 6_000

    fun project(out: JSONObject, raw: JSONObject, header: (String) -> String?) {
        val body = (raw.opt("messageText") as? String) ?: (raw.opt("message_text") as? String)
        val masked = body?.take(BODY_LIMIT)?.let(GmailPrivacyMask::mask)?.let(BackupSecretValues::text)
        out.put("untrusted_body", masked?.take(BODY_LIMIT))
            .put("body_unavailable", body == null)
            .put("body_truncated", (body?.length ?: 0) > BODY_LIMIT || (masked?.length ?: 0) > BODY_LIMIT)
            .put("promise_identity", identities(raw, header))
            .put("promise_message_time", receivedTime(raw)?.toString())
    }

    private fun receivedTime(raw: JSONObject): Instant? {
        val epoch = raw.opt("internalDate")?.toString()?.toLongOrNull()
        if (epoch != null) return Instant.ofEpochMilli(epoch)
        val value = raw.opt("messageTimestamp") as? String ?: return null
        return try { Instant.parse(value) } catch (_: DateTimeParseException) { null }
    }

    fun identities(raw: JSONObject, header: (String) -> String?): JSONObject {
        val from = mailbox(header("From") ?: raw.optString("from").ifBlank { raw.optString("sender") })
        val to = mailbox(header("To") ?: raw.optString("to"))
        val auto = header("Auto-Submitted")?.trim()?.let { it.isNotEmpty() && !it.equals("no", true) } == true
        val bulk = header("Precedence")?.trim()?.lowercase() in setOf("bulk", "list", "junk")
        return JSONObject().put("from", from).put("to", to).put("automated",
            auto || bulk || !header("List-Unsubscribe").isNullOrBlank() ||
                systemSender.containsMatchIn(from?.optString("address").orEmpty()))
    }

    private fun mailbox(raw: String): JSONObject? {
        val text = raw.trim()
        if (text.length > 380 || text.any(Char::isISOControl)) return null
        val address = if (text.endsWith(">")) text.substringAfterLast('<').dropLast(1).trim() else text
        if (address.length > 254 || !email.matches(address)) return null
        val label = if ('<' in text) text.substringBeforeLast('<').trim().trim('"') else ""
        // Skip multi-recipient rows rather than guessing which person the promise is owed to.
        if (label.any { it in "<>,;@" }) return null
        val masked = GmailPrivacyMask.mask(label.take(80))
        return JSONObject().put("address", address).put("name", masked.ifBlank { address })
    }
}
