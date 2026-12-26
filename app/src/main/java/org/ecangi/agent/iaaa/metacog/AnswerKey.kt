package org.ecangi.agent.iaaa.metacog

import org.ecangi.agent.iaaa.council.CouncilCompare
import java.math.BigDecimal

/**
 * When two answers are the same answer: same numbers with the same units, or the same words and signs. In doubt they
 * are kept apart: that costs one more path, while joining "2 < 3" with "2 > 3" would let one answer refute the other.
 */
object AnswerKey {
    private val BARE_NUMBER = Regex("\\s*[-−]?[\\p{Nd}.,٫٬]+\\s*%?\\s*\\p{L}*\\s*[.!]?\\s*")
    private const val NUMBER = "\\p{Nd}+(?:[.,:٫٬]\\p{Nd}+)*"
    private const val WORD = "[\\p{L}\\p{M}\\p{N}]+"
    /** Signs that change the meaning. A hyphen inside a word and an exclamation mark after one do not. */
    private const val SIGN = "[\\p{S}*/%&()\\[\\]{}]|!(?==)|(?<=\\p{Nd})!|(?<!\\p{L})[-−]|[-−](?!\\p{L})"
    private val TOKEN = Regex("$NUMBER|$WORD|$SIGN")
    private val BRACKETS = setOf("(", ")", "[", "]", "{", "}")

    /** Null when there is nothing to compare. */
    fun of(answer: String): String? {
        val number = if (BARE_NUMBER.matches(answer)) CouncilCompare.numbersWithUnits(answer).singleOrNull() else null
        return if (number != null) {
            val percent = if ('%' in answer) "%" else ""
            "#" + plain(number.first) + percent + number.second
        } else words(answer.lowercase())
    }

    private fun words(text: String): String? {
        val all = TOKEN.findAll(text).map { it.value.replace('−', '-') }.toList()
        val hasSigns = all.any { it !in BRACKETS && it.none(Char::isLetterOrDigit) }
        // Brackets matter in a formula and are only style in a sentence.
        val kept = if (hasSigns) all else all - BRACKETS
        return kept.takeIf { list -> list.any { it.any(Char::isLetterOrDigit) } }
            ?.joinToString(" ") { token -> token.map(::digit).joinToString("") }
    }

    private fun digit(c: Char): Char = if (c.isDigit()) '0' + c.digitToInt() else c

    private fun plain(number: String): String =
        number.toBigDecimalOrNull()?.let { if (it.signum() == 0) BigDecimal.ZERO else it.stripTrailingZeros() }
            ?.toPlainString() ?: number
}
