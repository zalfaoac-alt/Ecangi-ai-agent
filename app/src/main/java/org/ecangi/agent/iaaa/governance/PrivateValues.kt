package org.ecangi.agent.iaaa.governance

import org.ecangi.agent.iaaa.deepmemory.BackupSecretValues
import org.ecangi.agent.iaaa.deepmemory.SecretFilter
import java.math.BigInteger

/**
 * PRC-04, 07, 08: finds the private values inside a text by their own shape and check digits, whatever language is
 * written around them. A number that only looks long (a time stamp, a decimal, a row of a table) is left alone.
 */
internal object PrivateValues {
    /** What a value is; the order is from the most to the least harmful when it gets out. */
    enum class Kind(val financial: Boolean = false) {
        SECRET, KEY, CARD(true), IBAN(true), ACCOUNT(true), PHONE, EMAIL
    }

    data class Found(val range: IntRange, val kind: Kind)

    private val KEYS = listOf(
        Regex("\\b(?:sk|pk|rk|gsk|tvly|AIza|ghp|gho|ghs|github_pat|xox[abprs]|AKIA|ASIA)[-_A-Za-z0-9]{16,}"),
        Regex("\\beyJ[A-Za-z0-9_-]{10,}\\.[A-Za-z0-9_-]{10,}\\.[A-Za-z0-9_-]{10,}"),
        Regex("-----BEGIN [A-Z ]*PRIVATE KEY-----[\\s\\S]*?-----END [A-Z ]*PRIVATE KEY-----"))

    /** The value after a label. Without ":" it must itself look like a password or a code, so "password reset" stays. */
    private const val LABEL = "(?:\\b(?:password|passcode|passwort|pin|otp|cvv|cvc|mot de passe|code secret|contrasena|senha|sifre|" +
        "parola|wachtwoord)\\b|contraseña|şifre|пароль|пин-код|hasło|كلمة (?:ال)?(?:سر|مرور)|الرمز السري|رمز التحقق|رمز عبور|" +
        "رمز یکبار مصرف|密码|密碼|口令|验证码|驗證碼|비밀번호|暗証番号|パスワード|पासवर्ड)"
    private val LABELLED = listOf(
        Regex("(?iu)$LABEL\\s*[:=：]\\s*(\\S+)"),
        Regex("(?iu)$LABEL\\s*[،,]?\\s*(?:\\p{L}{1,6}\\s+){0,2}((?=\\S*[0-9])[^\\s:=：]\\S{3,})"))

    private val GIVEN = LABELLED + BackupSecretValues.credentialValue

    private val GROUPED = Regex("(?<![0-9.])(?:[0-9]{4}[ -][0-9]{4}[ -][0-9]{4}[ -][0-9]{1,4}(?:[ -][0-9]{1,3})?|" +
        "[0-9]{4}[ -][0-9]{6}[ -][0-9]{4,5})(?![0-9])")
    private val LONG = Regex("(?<![0-9.,])[0-9]{13,19}(?![0-9]|[.,][0-9])")
    private val NAMED_ACCOUNT = Regex("(?i)(?:\\baccount\\s+(?:no\\.?|number)|\\bacct\\b|numéro de compte|\\bRIB\\b|" +
        "رقم (?:ال)?حساب\\p{L}{0,3})[^0-9\\n]{0,24}([0-9][0-9 -]{4,22}[0-9])")
    private val IBAN = Regex("(?i)(?<![A-Z0-9])[A-Z]{2}[0-9]{2}(?: ?[A-Z0-9]{4}){2,7}(?: ?[A-Z0-9]{1,3})?(?![A-Z0-9])")
    private val PHONE = Regex("(?<![0-9A-Za-z+])(?:\\+|00)[1-9](?:[ ().-]{0,2}[0-9]){7,14}(?![0-9])")
    private val EMAIL = Regex("(?<![A-Za-z0-9._%+-])[A-Za-z0-9._%+-]{1,64}@[A-Za-z0-9-]+(?:\\.[A-Za-z0-9-]+)*\\.[A-Za-z]{2,}")

    /** A number inside the address of a page names the page; without it the page cannot be opened. */
    private val LINK = Regex("https?://[^\\s<>\"]+")
    private const val MATHS = "+×*÷^%=/−<>"

    private const val CARD_BASE = 10
    private const val DOUBLED = 9
    private const val IBAN_CHECK = 97
    private const val IBAN_HEAD = 4
    private const val SHORTEST_IBAN = 15
    private const val STAMP_DIGITS = 13
    private val STAMPS = 1_400_000_000_000L..2_200_000_000_000L

    /** Not overlapping, from the start of the text to its end. */
    fun find(text: String): List<Found> {
        val ascii = SecretFilter.asciiDigits(text)
        val all = ArrayList<Found>()
        KEYS.forEach { p -> p.findAll(ascii).forEach { all += Found(it.range, Kind.KEY) } }
        SecretFilter.recoveryCodes(ascii).forEach { all += Found(it, Kind.KEY) }
        GIVEN.forEach { p -> p.findAll(ascii).mapNotNull { it.groups[1] }.filterNot { Pseudonyms.hasToken(it.value) }
            .forEach { all += Found(it.range, Kind.SECRET) } }
        all += accounts(ascii)
        PHONE.findAll(ascii).forEach { all += Found(it.range, Kind.PHONE) }
        EMAIL.findAll(ascii).filterNot { Pseudonyms.hasToken(it.value) }.forEach { all += Found(it.range, Kind.EMAIL) }
        var end = -1
        return all.sortedWith(compareBy({ it.range.first }, { -it.range.last }, { it.kind }))
            .filter { found -> (found.range.first > end).also { if (it) end = found.range.last } }
    }

    /** The numbers of his money: cards, named or long accounts, and IBANs. */
    private fun accounts(ascii: String): List<Found> = buildList {
        val links = LINK.findAll(ascii).map { it.range }.toList()
        GROUPED.findAll(ascii).filter { luhn(it.value) }.forEach { add(Found(it.range, Kind.CARD)) }
        LONG.findAll(ascii).filter { m -> links.none { m.range.first in it } }.forEach { m -> long(m, ascii)?.let { add(Found(m.range, it)) } }
        NAMED_ACCOUNT.findAll(ascii).mapNotNull { it.groups[1] }.forEach { add(Found(it.range, Kind.ACCOUNT)) }
        IBAN.findAll(ascii).forEach { m -> iban(m)?.let { add(Found(it, Kind.IBAN)) } }
    }

    private val ASKED = Regex("(?iu)$LABEL|passphrase|\\bapi key\\b|رمز سري|مفتاح سري|\\bcard number\\b|رقم (?:ال)?بطاقة|num[ée]ro de carte")

    /** Words that ask for a secret, not a secret itself. */
    fun asksForSecret(text: String): Boolean = ASKED.containsMatchIn(text)

    fun financial(text: String): Boolean = find(text).any { it.kind.financial }

    /** A long run of digits: a card when its check digit is right, otherwise an account; never a time stamp or part of a name. */
    private fun long(found: MatchResult, text: String): Kind? {
        val value = found.value
        val before = text.getOrNull(found.range.first - 1)
        val named = before != null && (before in 'A'..'Z' || before in 'a'..'z' || before == '_')
        return when {
            named || value.length == STAMP_DIGITS && value.toLong() in STAMPS -> null
            luhn(value) -> Kind.CARD
            before != null && before in "/=-#" || calculated(found.range, text) -> null
            else -> Kind.ACCOUNT
        }
    }

    /** A number he wants to calculate with must stay a number. */
    private fun calculated(range: IntRange, text: String): Boolean =
        listOf(text.substring(0, range.first).trimEnd().lastOrNull(), text.substring(range.last + 1).trimStart().firstOrNull())
            .any { it != null && it in MATHS }

    internal fun luhn(value: String): Boolean {
        val digits = value.filter { it in '0'..'9' }.map { it - '0' }
        if (digits.all { it == 0 }) return false
        return digits.reversed().withIndex().sumOf { (i, d) ->
            if (i % 2 == 0) d else (d * 2).let { if (it > DOUBLED) it - DOUBLED else it }
        } % CARD_BASE == 0
    }

    /** The part that is a real IBAN (its remainder is 1); a whole one without spaces is hidden even when mistyped. */
    private fun iban(found: MatchResult): IntRange? {
        val text = found.value
        val ends = text.indices.reversed().filter { it == text.lastIndex || text[it + 1] == ' ' }
        val real = ends.firstOrNull { valid(text.substring(0, it + 1)) }
        return when {
            real != null -> found.range.first..found.range.first + real
            ' ' !in text && text == text.uppercase() && text.length >= SHORTEST_IBAN && text.count(Char::isDigit) > text.length / 2 -> found.range
            else -> null
        }
    }

    private fun valid(text: String): Boolean {
        val plain = text.replace(" ", "")
        if (plain.length < SHORTEST_IBAN) return false
        val turned = plain.drop(IBAN_HEAD) + plain.take(IBAN_HEAD)
        return BigInteger(turned.map { Character.getNumericValue(it) }.joinToString("")).mod(BigInteger.valueOf(IBAN_CHECK.toLong())) == BigInteger.ONE
    }
}
