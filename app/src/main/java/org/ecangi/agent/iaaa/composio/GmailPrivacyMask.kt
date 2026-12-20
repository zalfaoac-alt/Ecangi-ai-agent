package org.ecangi.agent.iaaa.composio

/** Card numbers and one-time codes in mail text never reach the model; the rest of the text is unchanged. */
internal object GmailPrivacyMask {
    private const val WORDS = "\\b(?:code|otp|pin|passcode|password|verification)\\b|رمز|كلمة المرور|mot de passe"
    private const val DIGITS = "\\d(?:[ -]?\\d){3,7}"
    private val card = Regex("(?<!\\d)\\d(?:[ -]?\\d){12,18}(?!\\d)")
    private val after = Regex("(?i)((?:$WORDS)\\D{0,25}?)($DIGITS)(?!\\d)")
    private val before = Regex("(?i)(?<!\\d)$DIGITS(?!\\d)(?=\\D{0,25}?(?:$WORDS))")

    private fun unicodeDigits(pattern: Regex): Regex = Regex(pattern.pattern.replace("\\d", "\\p{Nd}"))
    private val unicodeCard = unicodeDigits(card)
    private val unicodeAfter = unicodeDigits(after)
    private val unicodeBefore = unicodeDigits(before)

    fun mask(text: String): String = maskWith(text, card, after, before)

    // Promise evidence must preserve non-secret characters; only redact the matching Unicode digit spans.
    internal fun maskUnicode(text: String): String = maskWith(text, unicodeCard, unicodeAfter, unicodeBefore)

    private fun maskWith(text: String, cardPattern: Regex, afterPattern: Regex, beforePattern: Regex): String =
        text.replace(cardPattern, "[card number hidden]")
            .replace(afterPattern) { it.groupValues[1] + "[code hidden]" }
            .replace(beforePattern, "[code hidden]")
}
