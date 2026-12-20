package org.ecangi.agent.iaaa.composio

import java.util.Locale
import org.json.JSONObject

/** Exact owner-facing connector approval preview, kept separate from transport. */
internal object ComposioApprovalPreview {
    fun text(review: ComposioClient.Reviewed, args: JSONObject, language: String): String {
        val arabic = language == "ar"
        fun localized(ar: String, en: String) = if (arabic) ar else en
        fun safe(value: String, multiline: Boolean = false) = buildString {
            var offset = 0
            while (offset < value.length) {
                val codePoint = value.codePointAt(offset)
                if (multiline && (codePoint == 10 || codePoint == 9)) appendCodePoint(codePoint)
                else if (Character.getType(codePoint) == Character.FORMAT.toInt() || Character.isISOControl(codePoint))
                    Character.toChars(codePoint).forEach { append("\\u%04x".format(Locale.ROOT, it.code)) }
                else appendCodePoint(codePoint)
                offset += Character.charCount(codePoint)
            }
        }
        val notice = when {
            review.showsChargeWarning -> localized("قد يترتب رسوم.", "This action may incur a charge.")
            review.tier == ComposioGate.Tier.READ_ONLY ->
                localized("يتطلب موافقتك لاختيار الحساب الذي سيُقرأ منه.", "Confirm which account may be read.")
            else -> localized("يتطلب موافقتك لأنه يغيّر شيئاً في حسابك.",
                "This requires your approval because it changes your account.")
        }
        val fields = args.keys().asSequence().sorted().joinToString("\n") { key ->
            safe(key) + ": " + safe(args.opt(key).toString(), multiline = true)
        }
        return listOf(
            localized("الإجراء:", "Action:") + " " + safe(review.action),
            localized("الأداة:", "Tool:") + " " + safe(review.slug),
            notice,
            fields.takeIf { it.isNotEmpty() }?.let { localized("التفاصيل:", "Details:") + "\n" + it }
        ).filterNotNull().joinToString("\n\n")
    }
}
