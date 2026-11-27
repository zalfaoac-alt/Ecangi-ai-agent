package org.ecangi.agent.iaaa.deepmemory

/**
 * Memory keeps everything the owner says except secrets: a stolen backup file must not open his accounts.
 * Card and account numbers, IBANs, passwords, PINs, one-time codes and API keys are never stored.
 */
object SecretFilter {
    private val PATTERNS = listOf(
        Regex("(?<![0-9٠-٩])(?:[0-9٠-٩][ -]?){13,19}(?![0-9٠-٩])"),                 // card / account numbers
        Regex("\\b[A-Z]{2}\\d{2}[A-Z0-9]{11,30}\\b"),                           // IBAN
        Regex("\\b(?:sk|pk|gsk|tvly|AIza)[-_A-Za-z0-9]{16,}"),                  // API keys
        Regex("(?i)(?:\\b(?:password|passcode|pin|otp|cvv|mot de passe|code secret)\\b|كلمة (?:ال)?(?:سر|مرور)|الرمز السري|" +
            "رمز التحقق)\\s*[:=،,]?\\s*\\S+")
    )

    fun isSecret(text: String): Boolean = PATTERNS.any { it.containsMatchIn(text) }

    /** Copies kept outside the app (the backup) carry "•••" where a secret was typed. */
    fun mask(text: String): String = PATTERNS.fold(text) { t, p -> p.replace(t, "•••") }
}
