package org.ecangi.agent.iaaa.composio

import org.ecangi.agent.cleanv2.latin
import org.ecangi.agent.cleanv2.words
import java.util.Locale
import org.json.JSONObject

/** Exact owner-facing connector approval preview, kept separate from transport. */
internal object ComposioApprovalPreview {
    fun text(review: ComposioClient.Reviewed, args: JSONObject, language: String): String {
        val arabic = language == "ar"
        fun localized(ar: String, en: String) = if (arabic) ar else latin(ar, en)
        val notice = when {
            review.tier == ComposioGate.Tier.MONEY -> localized(
                "💰 هذا يخص مالك: قد يدفع أو يحوّل أو يبيع أو يطلب باسمك. لا يتم إلا إذا وافقت عليه الآن، ولهذه المرة فقط.",
                "💰 This touches your money: it may pay, transfer, sell or order in your name. It happens only if you approve it now, this once.")
            review.showsChargeWarning -> localized("قد يترتب رسوم.", "This action may incur a charge.")
            review.tier == ComposioGate.Tier.READ_ONLY ->
                localized("يتطلب موافقتك لاختيار الحساب الذي سيُقرأ منه.", "Confirm which account may be read.")
            else -> localized("يتطلب موافقتك لأنه يغيّر شيئاً في حسابك.",
                "This requires your approval because it changes your account.")
        }
        val fields = args.keys().asSequence().sorted().joinToString("\n") { key ->
            fieldName(key, arabic) + ": " + safe(args.opt(key).toString(), multiline = true)
        }
        return listOf(
            localized("الإجراء:", "Action:") + " " + actionName(review, arabic),
            if (review.slug in MAIL_WRITES) localized(
                "سيُرسَل هذا البريد باسمك فور موافقتك، ولا يمكن سحبه بعد ذلك.",
                "This email is sent in your name the moment you approve, and cannot be recalled.") else null,
            MailDeleteNotice.text(review.slug, args, language),
            localized("الأداة:", "Tool:") + " " + safe(review.slug),
            notice,
            fields.takeIf { it.isNotEmpty() }?.let { localized("التفاصيل:", "Details:") + "\n" + it }
        ).filterNotNull().joinToString("\n\n")
    }

    private val MAIL_WRITES = setOf("GMAIL_SEND_EMAIL", "GMAIL_REPLY_TO_THREAD")

    /** A name the owner reads in his language; connector wording is kept only for tools Eagle does not know. */
    private fun actionName(review: ComposioClient.Reviewed, arabic: Boolean): String = when (review.slug) {
        "GMAIL_SEND_EMAIL" -> words(arabic, "إرسال بريد إلكتروني")
        "GMAIL_REPLY_TO_THREAD" -> words(arabic, "الرد على رسالة")
        else -> safe(review.action)
    }

    private fun fieldName(key: String, arabic: Boolean): String {
        if (!arabic && Locale.getDefault().language != "fr") return safe(key)
        return when (key) {
            "recipient_email" -> words(arabic, "إلى")
            "subject" -> words(arabic, "الموضوع")
            "body", "message_body" -> words(arabic, "النص")
            "cc" -> words(arabic, "نسخة (CC)")
            "bcc" -> words(arabic, "نسخة مخفية (BCC)")
            "thread_id" -> words(arabic, "المحادثة")
            else -> safe(key)
        }
    }

    private fun safe(value: String, multiline: Boolean = false) = buildString {
        var offset = 0
        while (offset < value.length) {
            val codePoint = value.codePointAt(offset)
            if (multiline && (codePoint == '\n'.code || codePoint == '\t'.code)) appendCodePoint(codePoint)
            else if (Character.getType(codePoint) == Character.FORMAT.toInt() || Character.isISOControl(codePoint))
                Character.toChars(codePoint).forEach { append("\\u%04x".format(Locale.ROOT, it.code)) }
            else appendCodePoint(codePoint)
            offset += Character.charCount(codePoint)
        }
    }
}
