package org.ecangi.agent.iaaa.metacog

import org.ecangi.agent.iaaa.council.CouncilCompare
import java.math.BigDecimal

/**
 * When two answers are the same answer: same numbers with the same units, or the same words and signs. In doubt they
 * are kept apart: that costs one more path, while joining "2 < 3" with "2 > 3" would let one answer refute the other.
 */
object AnswerKey {
    private val BARE_NUMBER = Regex("\\s*[-−]?[\\p{Nd}.,٫٬]+\\s*%?\\s*\\p{L}*\\s*[.!]?\\s*")
    private val TOKEN = Regex("\\p{Nd}+(?:[.,:٫٬]\\p{Nd}+)*|[\\p{L}\\p{M}\\p{N}]+|\\S")
    private val DASH = Regex("[\\p{Pd}−]")
    private val BRACKETS = setOf("(", ")", "[", "]", "{", "}")
    private const val QUOTES = "\"“”«»„"
    private const val PAUSES = ".,;:!?،؛؟…"

    /** Null when there is nothing to compare. */
    fun of(answer: String): String? {
        val number = if (BARE_NUMBER.matches(answer)) CouncilCompare.numbersWithUnits(answer).singleOrNull() else null
        return if (number != null) {
            val percent = if ('%' in answer) "%" else ""
            "#" + plain(number.first) + percent + number.second
        } else words(answer.lowercase())
    }

    /** Every sign counts unless it is known to be mere style; a sign nobody thought of keeps two answers apart. */
    private fun words(text: String): String? {
        val all = TOKEN.findAll(text).filterNot { isStyle(text, it.range.first) }
            .map { DASH.replace(it.value, "-") }.toList()
        val hasSigns = all.any { it !in BRACKETS && it.none(Char::isLetterOrDigit) }
        // Brackets matter in a formula and are only style in a sentence.
        val kept = if (hasSigns) all else all - BRACKETS
        return kept.takeIf { list -> list.any { it.any(Char::isLetterOrDigit) } }
            ?.joinToString(" ") { token -> token.map(::digit).joinToString("") }
    }

    private fun isStyle(text: String, at: Int): Boolean {
        val before = text.take(at)
        val after = text.drop(at + 1)
        return when (val c = text[at]) {
            in QUOTES -> true
            // Punctuation after something and before a space, more punctuation or the end. "!true" and "5!" stay.
            in PAUSES -> (after.isEmpty() || after[0].isWhitespace() || after[0] in PAUSES || after[0] in QUOTES) &&
                !(c == '!' && before.lastOrNull()?.isDigit() == true) && before.isNotBlank()
            // The hyphen of a compound word; in "x-y" it is a minus.
            else -> DASH.matches(c.toString()) && before.takeLast(2).length == 2 && after.take(2).length == 2 &&
                (before.takeLast(2) + after.take(2)).all { it.isLetter() }
        }
    }

    private fun digit(c: Char): Char = if (c.isDigit()) '0' + c.digitToInt() else c

    private fun plain(number: String): String =
        number.toBigDecimalOrNull()?.let { if (it.signum() == 0) BigDecimal.ZERO else it.stripTrailingZeros() }
            ?.toPlainString() ?: number
}
