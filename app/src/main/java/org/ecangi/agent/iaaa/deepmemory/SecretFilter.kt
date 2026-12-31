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

    private val NUMBER = Regex("(?<![0-9])(?:[0-9][ -]?){13,19}(?![0-9])")

    /**
     * The name a program gives a file or an order (8-4-4-4-12). Some hold a long run of digits by chance: no card
     * number.
     */
    private val NAME = Regex("(?i)(?<![0-9a-z])(?=[0-9-]*[a-f])[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}(?![0-9a-z])")
    private fun numbers(ascii: String): Sequence<IntRange> =
        NUMBER.findAll(NAME.replace(ascii) { "x".repeat(it.value.length) }).map { it.range }

    private val SHAPES = listOf(
        Regex("\\b[A-Z]{2}\\d{2}[A-Z0-9]{11,30}\\b"),
        Regex("(?i)\\bEAGLE(?:[ -]?[0-9A-Z]{4}){9}\\b")
    ) + KEY_SHAPES
    private val PATTERNS = SHAPES + listOf(
        // A delimiter or connecting word identifies a value; without one, require a value with digits.
        Regex("(?iu)$LABEL(?:\\s*[:=：،,]\\s*|\\s+(?:is|est|es|ist|هو|هي)\\s+)\\S+"),
        Regex("(?iu)$LABEL\\s+(?=\\S*[0-9])\\S{3,}"))

    internal fun maskKeyShapes(text: String): String = KEY_SHAPES.fold(text) { value, rule -> rule.replace(value, "•••") }

    /**
     * A label that is given a value, also inside a longer name ("mypassword:"). A comma only goes on with the
     * sentence.
     */
    private val GIVEN = Regex("(?iu)" + LABEL.replace("\\b", "") + "\\s*[:=：＝]\\s*")

    /** His recovery code however he writes it, also without "EAGLE". Its check characters tell it from other text. */
    private val CODE = Regex("(?i)(?<![0-9A-Z])(?=([0-9A-Z](?:[^\\p{L}\\p{N}]{0,3}[0-9A-Z]){35})(?![0-9A-Z]))")
    internal fun recoveryCodes(ascii: String): Sequence<IntRange> = CODE.findAll(ascii)
        .mapNotNull { it.groups[1] }.filter { RecoveryCode.normalize(it.value.toCharArray()) != null }.map { it.range }

    private fun shaped(ascii: String): List<IntRange> =
        SHAPES.flatMap { p -> p.findAll(ascii).map { it.range }.toList() } + numbers(ascii) + recoveryCodes(ascii)

    /**
     * What a public search must not receive, as places in the original words. All are found before anything is removed, so
     * that one finding cannot cut another short. [named] = places another rule found; they count as part of a labelled value.
     */
    internal fun searchSpans(text: String, named: List<IntRange> = emptyList()): List<IntRange> {
        val ascii = asciiDigits(text)
        val shaped = shaped(ascii) + named
        return shaped + given(ascii, shaped)
    }

    /**
     * From each label to the end of its value: quoted words whole, and the word after a number or key that stands first.
     * A copy he keeps ([copy]) loses that word only when it holds a digit; a public search never gets it.
     */
    private fun given(ascii: String, shaped: List<IntRange>, copy: Boolean = false): List<IntRange> = GIVEN.findAll(ascii).map { label ->
        val first = label.range.last + 1
        var at = first
        while (true) {
            at = (shaped.firstOrNull { at in it } ?: break).last + 1
            while (at < ascii.length && ascii[at] != '\n' && !ascii[at].isLetterOrDigit()) at++
        }
        val end = wordEnd(ascii, at)
        val ordinary = copy && at > first && ascii.substring(at, end).none(Char::isDigit)
        label.range.first until (if (ordinary) first else end)
    }.toList()

    fun isSecret(text: String): Boolean {
        val ascii = asciiDigits(text)
        return PATTERNS.any { it.containsMatchIn(ascii) } || numbers(ascii).any() || recoveryCodes(ascii).any() ||
            BackupSecretValues.namedSpans(ascii).isNotEmpty() || BackupSecretValues.hasQueryCredential(ascii)
    }

    /** Copies kept outside the app (the backup) carry "•••" where a secret was typed. Only the secret span changes:
     *  digits and other text outside it keep their original form. */
    fun mask(raw: String): String {
        val text = BackupSecretValues.redactQuery(org.ecangi.agent.iaaa.ReceiptMarks.strip(raw))
        val ascii = asciiDigits(text)
        val shaped = shaped(ascii)
        val spans = (PATTERNS.flatMap { p -> p.findAll(ascii).map { it.range } } + shaped + BackupSecretValues.namedSpans(ascii) +
            given(ascii, shaped + SearchCredentials.spans(ascii), copy = true))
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

private val QUOTES = mapOf('"' to '"', '\'' to '\'', '«' to '»', '“' to '”')

/** The end of the word at [at]; quoted words count as one. */
private fun wordEnd(ascii: String, at: Int): Int {
    val closed = ascii.getOrNull(at)?.let(QUOTES::get)?.let { ascii.indexOf(it, at + 1) } ?: -1
    val from = if (closed > 0) closed + 1 else at
    return (from until ascii.length).firstOrNull { ascii[it].isWhitespace() } ?: ascii.length
}
