package org.ecangi.agent.iaaa.composio

/**
 * Card numbers and one-time codes in mail text never reach the model, in the digits of any script; every other
 * character stays as it was written.
 */
internal object GmailPrivacyMask {
    private const val WORDS = "\\b(?:code|otp|pin|passcode|password|verification)\\b|رمز|كلمة المرور|mot de passe"
    private const val DIGITS = "\\p{Nd}(?:[ -]?\\p{Nd}){3,7}"
    private val card = Regex("(?<!\\p{Nd})\\p{Nd}(?:[ -]?\\p{Nd}){12,18}(?!\\p{Nd})")
    private val after = Regex("(?i)((?:$WORDS)\\P{Nd}{0,25}?)($DIGITS)(?!\\p{Nd})")
    private val before = Regex("(?i)(?<!\\p{Nd})$DIGITS(?!\\p{Nd})(?=\\P{Nd}{0,25}?(?:$WORDS))")

    fun mask(text: String): String = org.ecangi.agent.iaaa.deepmemory.BackupSecretValues.credentialsOnly(text).replace(card, "[card number hidden]")
        .replace(after) { it.groupValues[1] + "[code hidden]" }
        .replace(before, "[code hidden]")
}
