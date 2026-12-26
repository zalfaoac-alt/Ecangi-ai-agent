package org.ecangi.agent.iaaa.deepmemory

/**
 * Memory keeps everything the owner says except secrets: a stolen backup file must not open his accounts.
 * Card and account numbers, IBANs, passwords, PINs, one-time codes and API keys are never stored.
 *
 * Language-independent by design: the card, IBAN and API-key shapes are recognised whatever the label is written in,
 * and digits of every script are read as ASCII first. The label list only adds recognition for passwords and codes; a
 * secret whose label is unknown is still caught when its value has a secret's shape.
 */
object SecretFilter {
    private val SHAPES = listOf(
        Regex("(?<![0-9])(?:[0-9][ -]?){13,19}(?![0-9])"),                       // card / account numbers
        Regex("\\b[A-Z]{2}\\d{2}[A-Z0-9]{11,30}\\b"),                           // IBAN
        Regex("\\b(?:sk|pk|gsk|tvly|AIza)[-_A-Za-z0-9]{16,}"),                  // API keys
        Regex("(?i)\\bEAGLE(?:[ -]?[0-9A-Z]{4}){9}\\b")                          // his memory recovery code
    )
    // ASCII labels need word boundaries; labels with other letters or scripts must not use \b (Java's \b ignores them).
    private const val LABEL = "(?iu)(?:\\b(?:password|passcode|pin|otp|cvv|mot de passe|code secret|contrasena|senha|passwort|sifre|parola|" +
        "wachtwoord)\\b|" +
        "contraseña|şifre|пароль|пин-код|hasło|كلمة (?:ال)?(?:سر|مرور)|الرمز السري|رمز التحقق|رمز عبور|رمز یکبار مصرف|" +
        "密码|密碼|口令|验证码|驗證碼|비밀번호|暗証番号|パスワード|पासवर्ड)"
    private val PATTERNS = SHAPES + Regex(LABEL + "\\s*[:=：،,]?\\s*\\S+")
    // A search needs the mark after the label, so that "best password manager" and "OTP not received" still leave as they are;
    // the label may then stand inside a longer name ("mypassword:").
    private val MARKED = Regex(LABEL.replace("\\b", "") + "\\s*[:=：،,]\\s*\\S+")

    /** His recovery code however he writes it, also without "EAGLE". Its check characters tell it from other text. */
    private val CODE = Regex("(?i)(?<![0-9A-Z])(?=([0-9A-Z](?:[^\\p{L}\\p{N}]{0,3}[0-9A-Z]){35})(?![0-9A-Z]))")
    internal fun recoveryCodes(ascii: String): Sequence<IntRange> = CODE.findAll(ascii)
        .mapNotNull { it.groups[1] }.filter { RecoveryCode.normalize(it.value.toCharArray()) != null }.map { it.range }

    /** What a public search must not receive, as places in the original words (Dot, SEC-R02). */
    internal fun searchSpans(text: String): List<IntRange> {
        val ascii = asciiDigits(text)
        return (SHAPES + MARKED).flatMap { p -> p.findAll(ascii).map { it.range }.toList() } + recoveryCodes(ascii)
    }

    fun isSecret(text: String): Boolean {
        val ascii = asciiDigits(text)
        return PATTERNS.any { it.containsMatchIn(ascii) } || recoveryCodes(ascii).any()
    }

    /** Copies kept outside the app (the backup) carry "•••" where a secret was typed. Only the secret span changes:
     *  digits and other text outside it keep their original form. */
    fun mask(raw: String): String {
        val text = org.ecangi.agent.iaaa.ReceiptMarks.strip(raw)   // Eagle receipts never leave for a model
        val ascii = asciiDigits(text)
        val spans = (PATTERNS.flatMap { p -> p.findAll(ascii).map { it.range } } + recoveryCodes(ascii))
            .sortedBy { it.first }
        val out = StringBuilder()
        var pos = 0
        for (r in spans) {
            if (r.first < pos) { pos = maxOf(pos, r.last + 1); continue }   // two findings that overlap are hidden to the end of the longer
            out.append(text, pos, r.first).append("•••")
            pos = r.last + 1
        }
        return out.append(text.substring(pos)).toString()
    }

    /** Each digit of any script as its ASCII form, one character for one character, so match positions stay the same. */
    internal fun asciiDigits(text: String): String =
        buildString(text.length) { for (c in text) append(if (Character.isDigit(c)) '0' + Character.digit(c, 10) else c) }
}
