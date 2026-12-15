package org.ecangi.agent.iaaa.composio

/** Card numbers and one-time codes in mail text never reach the model; the rest of the text is unchanged. */
internal object GmailPrivacyMask {
    private val card = Regex("(?<!\\d)(?:\\d[ -]?){13,19}(?!\\d)")
    private val code = Regex(
        "(?i)((?:code|otp|pin|passcode|password|verification|رمز|كلمة المرور|mot de passe)\\D{0,25}?)(\\d{4,8})(?!\\d)")

    fun mask(text: String): String = text.replace(card, "[card number hidden]")
        .replace(code) { it.groupValues[1] + "[code hidden]" }
}
