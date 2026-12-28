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
    /** One inventory for backups, memory and the primary model's privacy boundary. */
    internal val KEY_SHAPES = listOf(
        Regex("\\b(?:sk|pk|rk|gsk|tvly|AIza|ghp|gho|ghs|github_pat|xox[abprs]|AKIA|ASIA)[-_A-Za-z0-9]{16,}"),
        Regex("\\beyJ[A-Za-z0-9_-]{10,}\\.[A-Za-z0-9_-]{10,}\\.[A-Za-z0-9_-]{10,}"),
        Regex("-----BEGIN [A-Z ]*PRIVATE KEY-----[\\s\\S]*?(?:-----END [A-Z ]*PRIVATE KEY-----|$)"))

    private const val LABEL = "(?:\\b(?:password|passcode|pin|otp|cvv|cvc|mot de passe|code secret|contrasena|senha|passwort|sifre|parola|" +
        "wachtwoord)\\b|contraseña|şifre|пароль|пин-код|hasło|كلمة (?:ال)?(?:سر|مرور)|الرمز السري|رمز التحقق|رمز عبور|رمز یکبار مصرف|" +
        "密码|密碼|口令|验证码|驗證碼|비밀번호|暗証番号|パスワード|पासवर्ड)"

    internal fun isCredentialLabel(label: String): Boolean = Regex("(?iu)^$LABEL$").matches(label.trim())

    private val PATTERNS = listOf(
        Regex("(?<![0-9])(?:[0-9][ -]?){13,19}(?![0-9])"),
        Regex("\\b[A-Z]{2}\\d{2}[A-Z0-9]{11,30}\\b"),
        Regex("(?i)\\bEAGLE(?:[ -]?[0-9A-Z]{4}){9}\\b"),
        // A delimiter or connecting word identifies a value; without one, require a value with digits.
        Regex("(?iu)$LABEL(?:\\s*[:=：،,]\\s*|\\s+(?:is|est|es|ist|هو|هي)\\s+)\\S+"),
        Regex("(?iu)$LABEL\\s+(?=\\S*[0-9])\\S{3,}")
    ) + KEY_SHAPES

    internal fun maskKeyShapes(text: String): String = KEY_SHAPES.fold(text) { value, rule -> rule.replace(value, "•••") }

    /** His recovery code however he writes it, also without "EAGLE". Its check characters tell it from other text. */
    private val CODE = Regex("(?i)(?<![0-9A-Z])(?=([0-9A-Z](?:[^\\p{L}\\p{N}]{0,3}[0-9A-Z]){35})(?![0-9A-Z]))")
    internal fun recoveryCodes(ascii: String): Sequence<IntRange> = CODE.findAll(ascii)
        .mapNotNull { it.groups[1] }.filter { RecoveryCode.normalize(it.value.toCharArray()) != null }.map { it.range }

    fun isSecret(text: String): Boolean {
        val ascii = asciiDigits(text)
        return PATTERNS.any { it.containsMatchIn(ascii) } || recoveryCodes(ascii).any() ||
            BackupSecretValues.namedSpans(ascii).isNotEmpty() || BackupSecretValues.hasQueryCredential(ascii)
    }

    /** Copies kept outside the app (the backup) carry "•••" where a secret was typed. Only the secret span changes:
     *  digits and other text outside it keep their original form. */
    fun mask(raw: String): String {
        val text = BackupSecretValues.redactQuery(org.ecangi.agent.iaaa.ReceiptMarks.strip(raw))
        val ascii = asciiDigits(text)
        val spans = (PATTERNS.flatMap { p -> p.findAll(ascii).map { it.range } } + recoveryCodes(ascii) +
            BackupSecretValues.namedSpans(ascii))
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
    internal fun asciiDigits(text: String): String = org.ecangi.agent.iaaa.NumericGlyphs.digits(text)
}
