package org.ecangi.agent.iaaa.composio

/** Card numbers and one-time codes in mail text never reach the model; the rest of the text is unchanged. */
internal object GmailPrivacyMask {
    private const val WORDS = "\\b(?:code|otp|pin|passcode|password|verification)\\b|رمز|كلمة المرور|mot de passe"
    private const val DIGITS = "\\d(?:[ -]?\\d){3,7}"
    private val card = Regex("(?<!\\d)\\d(?:[ -]?\\d){12,18}(?!\\d)")
    private val after = Regex("(?i)((?:$WORDS)\\D{0,25}?)($DIGITS)(?!\\d)")
    private val before = Regex("(?i)(?<!\\d)$DIGITS(?!\\d)(?=\\D{0,25}?(?:$WORDS))")

    fun mask(text: String): String = text.replace(card, "[card number hidden]")
        .replace(after) { it.groupValues[1] + "[code hidden]" }
        .replace(before, "[code hidden]")
}
