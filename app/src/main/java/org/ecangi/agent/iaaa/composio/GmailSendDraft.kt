package org.ecangi.agent.iaaa.composio

import org.json.JSONObject

/** One plain-text Gmail draft, without provider-dependent defaults for other recipients or attachments. */
internal class GmailSendDraft private constructor(
    private val address: String, private val name: String?, private val subject: String, private val body: String
) {
    fun payload(): JSONObject = JSONObject().put("recipient_email", address).put("subject", subject)
        .put("body", body).put("is_html", false)

    fun preview(showsChargeWarning: Boolean): String = buildString {
        appendLine("Send one email from the selected Gmail account.")
        if (showsChargeWarning) appendLine("This action may incur a charge.")
        appendLine("Recipient address: " + JSONObject.quote(address))
        appendLine("Recipient name (display only): " + (name?.let(JSONObject::quote) ?: "Not provided"))
        appendLine("Subject: " + JSONObject.quote(subject))
        appendLine("Attachments: none")
        appendLine("Body (plain text):")
        append(body)
    }

    companion object {
        const val SLUG = "GMAIL_SEND_EMAIL"
        private val keys = setOf("recipient_email", "recipient_name", "subject", "body", "is_html")
        private val localPart = Regex("[A-Za-z0-9_+!#$%&'*=/^`{|}~.-]{1,64}")
        private val domainPart = Regex("[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?")
        private val messageId = Regex("[A-Za-z0-9_-]{1,128}")

        fun parse(args: JSONObject): GmailSendDraft? {
            if (args.keys().asSequence().any { it !in keys } ||
                (args.has("is_html") && args.opt("is_html") != false)) return null
            val address = (args.opt("recipient_email") as? String)?.takeIf(::singleAddress) ?: return null
            val name = if (args.has("recipient_name"))
                (args.opt("recipient_name") as? String)?.takeIf { it.isNotBlank() && it.length <= 160 && safe(it) }
                    ?: return null
            else null
            val subject = (args.opt("subject") as? String)?.takeIf { it.length <= 998 && safe(it) } ?: return null
            val body = (args.opt("body") as? String)?.takeIf { safe(it, multiline = true) } ?: return null
            return GmailSendDraft(address, name, subject, body)
        }

        private fun singleAddress(address: String): Boolean {
            if (address.length !in 3..254) return false
            val parts = address.split('@')
            if (parts.size != 2) return false
            val local = parts[0]
            val domain = parts[1].split('.')
            return local.matches(localPart) && !local.startsWith('.') && !local.endsWith('.') && ".." !in local &&
                domain.size >= 2 && domain.all { it.matches(domainPart) }
        }

        private fun safe(value: String, multiline: Boolean = false): Boolean = value.codePoints().allMatch { c ->
            (multiline && c in setOf(9, 10)) || (!Character.isISOControl(c) &&
                Character.getType(c) !in setOf(Character.FORMAT.toInt(), Character.LINE_SEPARATOR.toInt(),
                    Character.PARAGRAPH_SEPARATOR.toInt(), Character.SURROGATE.toInt()))
        }

        /** A bare tool status, draft ID or thread ID is not evidence that Gmail sent a message. */
        fun sentMessageId(data: JSONObject?): String? {
            if (data == null) return null
            val nested = data.optJSONObject("data")
            if (nested != null && (data.opt("successful") != true || data.has("id"))) return null
            val sent = nested ?: data
            if (!sent.isNull("error") || sent.opt("success") == false || sent.opt("successful") == false) return null
            return (sent.opt("id") as? String)?.takeIf { it.matches(messageId) }
        }
    }
}
