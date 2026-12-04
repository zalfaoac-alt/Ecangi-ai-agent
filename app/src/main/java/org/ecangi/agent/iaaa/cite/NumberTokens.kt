package org.ecangi.agent.iaaa.cite

import java.math.BigDecimal

/** Language-neutral number tokens: Arabic-Indic digits, grouping and decimal commas map to one form. */
object NumberTokens {
    private val NUMBER = Regex("\\d+(?:[.,]\\d+)*")
    private val LIST_PREFIX = Regex("^\\s*(?:[-*\u2022]|\\d{1,2}[.)])\\s+")
    /** A table row that starts with a rank cell ("| 2 | Lando Norris |"): the rank is not a figure. */
    private val TABLE_RANK = Regex("^\\s*\\|\\s*\\d{1,2}\\s*\\|")
    /** French and SI thousands grouped with spaces ("519 127", "1 721 721"). */
    private val SPACE_GROUPED = Regex("(?<![\\d.,])\\d{1,3}(?:[ \u00A0\u202F]\\d{3})+(?!\\d)")
    private val GROUPED_COMMA = Regex("\\d{1,3}(?:,\\d{3})+(?:\\.\\d+)?")
    private val GROUPED_DOT = Regex("\\d{1,3}(?:\\.\\d{3}){2,}(?:,\\d+)?")
    private val DECIMAL_COMMA = Regex("\\d+,\\d+")
    private val PLAIN = Regex("\\d+(?:\\.\\d+)?")

    fun normalizeDigits(s: String): String {
        val out = StringBuilder(s.length)
        for (c in s) out.append(
            when (c) {
                in '\u0660'..'\u0669' -> '0' + (c - '\u0660')
                in '\u06F0'..'\u06F9' -> '0' + (c - '\u06F0')
                in '\uFF10'..'\uFF19' -> '0' + (c - '\uFF10')
                '\u066B' -> '.'
                '\u066C' -> ','
                else -> c
            }
        )
        return out.toString()
    }

    /** Removes one leading bullet or list number so "1. Item" does not count the 1. */
    fun stripListPrefix(s: String): String = TABLE_RANK.replaceFirst(LIST_PREFIX.replaceFirst(s, ""), "|")

    /** Japanese and Chinese units: 1億2243万 = 122,430,000; 53万 = 530,000; 1億2259万8千 = 122,598,000. */
    private val CJK = Regex("(?:(\\d+(?:\\.\\d+)?)[億亿])?(?:(\\d+(?:\\.\\d+)?)[万萬])?(?:(\\d+)千)?")

    private fun cjk(text: String): String = CJK.replace(text) { m ->
        val (oku, man, sen) = m.destructured
        if (m.value.none { it in "億亿万萬千" } || (oku.isEmpty() && man.isEmpty())) return@replace m.value
        var v = BigDecimal.ZERO
        if (oku.isNotEmpty()) v += BigDecimal(oku).multiply(BigDecimal("100000000"))
        if (man.isNotEmpty()) v += BigDecimal(man).multiply(BigDecimal("10000"))
        if (sen.isNotEmpty()) v += BigDecimal(sen).multiply(BigDecimal("1000"))
        " " + v.stripTrailingZeros().toPlainString() + " "
    }

    fun extract(text: String): Set<String> =
        NUMBER.findAll(SPACE_GROUPED.replace(cjk(normalizeDigits(text))) { it.value.filter(Char::isDigit) })
            .mapNotNull { canonical(it.value) }.toSet()

    internal data class Positioned(val value: String, val start: Int, val end: Int)
    private val POSITIONED = Regex("(?<![\\p{L}\\d])(?:\\d{1,3}(?:[ \u00A0\u202F]\\d{3})+(?:[.,]\\d+)?|\\d+(?:[.,]\\d+)*)")

    /** Spans relative to digit-normalized text (digit normalization preserves UTF-16 offsets). */
    internal fun positioned(text: String): List<Positioned> =
        POSITIONED.findAll(normalizeDigits(text)).mapNotNull { m ->
            canonical(m.value.filterNot { it == ' ' || it == '\u00A0' || it == '\u202F' })
                ?.let { Positioned(it, m.range.first, m.range.last + 1) }
        }.toList()

    fun canonical(raw: String): String? {
        val t = normalizeDigits(raw.trim())
        val plain = when {
            GROUPED_COMMA.matches(t) -> t.replace(",", "")
            GROUPED_DOT.matches(t) -> t.replace(".", "").replace(',', '.')
            DECIMAL_COMMA.matches(t) -> t.replace(',', '.')
            PLAIN.matches(t) -> t
            else -> return null
        }
        return try {
            BigDecimal(plain).stripTrailingZeros().toPlainString()
        } catch (_: NumberFormatException) {
            null
        }
    }
}
