package org.ecangi.agent.iaaa.metacog

import org.ecangi.agent.iaaa.council.CouncilCompare
import java.math.BigDecimal

/** When two answers are the same answer: same numbers with the same units, or the same words. Nothing is guessed. */
object AnswerKey {
    private val WORD = Regex("[\\p{L}\\p{M}\\p{N}]+")
    private val BARE_NUMBER = Regex("\\s*[-−]?[\\p{Nd}.,٫٬]+\\s*%?\\s*\\p{L}*\\s*[.!]?\\s*")

    /** Null when there is nothing to compare. */
    fun of(answer: String): String? {
        val number = if (BARE_NUMBER.matches(answer)) CouncilCompare.numbersWithUnits(answer).singleOrNull() else null
        return if (number != null) {
            val percent = if ('%' in answer) "%" else ""
            "#" + plain(number.first) + percent + number.second
        } else {
            WORD.findAll(answer.lowercase()).joinToString(" ") { it.value }.ifEmpty { null }
        }
    }

    private fun plain(number: String): String =
        number.toBigDecimalOrNull()?.let { if (it.signum() == 0) BigDecimal.ZERO else it.stripTrailingZeros() }
            ?.toPlainString() ?: number
}
