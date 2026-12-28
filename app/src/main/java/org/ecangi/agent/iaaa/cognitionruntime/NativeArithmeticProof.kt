package org.ecangi.agent.iaaa.cognitionruntime

import org.ecangi.agent.iaaa.NumericGlyphs
import org.ecangi.agent.iaaa.metacog.AnswerChecker
import org.ecangi.agent.iaaa.metacog.Check

/** A decisive local check for a complete literal expression only; no extraction from a model claim or narrative. */
internal object NativeArithmeticProof {
    private val expression = Regex("""\s*([+-]?\d{1,18}(?:\.\d{1,10})?)\s*([+*/-])\s*([+-]?\d{1,18}(?:\.\d{1,10})?)\s*""")
    fun forQuestion(question: String): AnswerChecker? {
        val match = expression.matchEntire(NumericGlyphs.digits(question)) ?: return null
        val (left, op, right) = match.destructured
        val a = left.toBigDecimal()
        val b = right.toBigDecimal()
        val expected = runCatching {
            when (op) {
                "+" -> a + b
                "-" -> a - b
                "*" -> a * b
                else -> a.divide(b) // refuse non-terminating results rather than pretending rounded values are exact
            }
        }.getOrNull() ?: return null
        return AnswerChecker { value ->
            val raw = NumericGlyphs.digits(value.trim())
            val number = raw.takeIf { it.length <= 80 && it.matches(Regex("[+-]?\\d+(?:\\.\\d+)?")) }
                ?.toBigDecimalOrNull()
            number?.let { Check(it.compareTo(expected) == 0, true, "Exact literal decimal arithmetic") }
        }
    }
}
