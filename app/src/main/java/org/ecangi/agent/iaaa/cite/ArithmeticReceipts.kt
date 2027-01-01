package org.ecangi.agent.iaaa.cite

import org.json.JSONObject
import java.math.BigDecimal
import org.ecangi.agent.iaaa.StrictJson
import org.ecangi.agent.iaaa.decimalOperand
import org.ecangi.agent.iaaa.integerResultMatches

/**
 * C5 final closure (B): complete arithmetic receipts. ArithmeticNativeTool records the operation, its ordered operands
 * and the Double result; a receipt keeps all four, distinct receipts are kept even when their results are equal, and a
 * sentence is a derived calculation only when it is itself one whole expression "a op b = c" that matches a receipt in
 * operation, operand order (either order only for + and ×) and value. Values are compared by numerical value
 * (BigDecimal.compareTo, scale ignored) with no rounding tolerance: the written result must equal the recorded one.
 * Not an expression evaluator: nothing is computed here beyond re-checking what the calculator already recorded.
 */
object ArithmeticReceipts {
    data class Receipt(val operation: String, val a: BigDecimal, val b: BigDecimal, val result: BigDecimal)

    private val OPS = setOf("add", "subtract", "multiply", "divide")
    private const val NUM = """([-−]?\d+(?:\.\d+)?)"""
    private val EXPRESSION = Regex("""^$NUM\s*([+\-−×x*/÷])\s*$NUM\s*=\s*$NUM(?:\s+\p{L}+)?\s*\.?$""")

    private fun number(o: JSONObject, key: String): BigDecimal? = decimalOperand(o.opt(key))

    /** The receipt of one successful arithmetic record, or null when anything is missing, malformed or inconsistent. */
    fun parse(output: String): Receipt? = StrictJson.objectOrNull(output)?.let(::decodeArithmetic)

    private fun decodeArithmetic(o: JSONObject): Receipt? {
        val op = (o.opt("operation") as? String)?.takeIf { it in OPS }
        val a = number(o, "a")
        val b = number(o, "b")
        val result = number(o, "result")
        return if (o.length() == 4 && op != null && a != null && b != null && result != null)
            checkedReceipt(op, a, b, result) else null
    }

    /** The calculator's own contract: an inconsistent receipt is rejected. */
    private fun checkedReceipt(op: String, a: BigDecimal, b: BigDecimal, result: BigDecimal): Receipt? {
        val (x, y) = a.toDouble() to b.toDouble()
        val expected = when (op) {
            "add" -> x + y
            "subtract" -> x - y
            "multiply" -> x * y
            else -> if (y == 0.0) null else x / y
        }
        return if (expected != null && expected == result.toDouble() && integerResultMatches(op, a, b, result))
            Receipt(op, a, b, result) else null
    }

    private fun value(s: String) = s.replace('−', '-').toBigDecimalOrNull()

    private fun operation(sign: String) = when (sign) {
        "+" -> "add"; "-", "−" -> "subtract"; "×", "x", "*" -> "multiply"; else -> "divide"
    }

    /** The receipt this sentence shows, if the sentence is exactly one expression matching one receipt; null otherwise. */
    fun shown(sentence: String, receipts: List<Receipt>): Receipt? {
        val m = EXPRESSION.find(CitedAnswerVerifier.stripMarkers(sentence).trim()) ?: return null
        val (sa, sign, sb, sr) = m.destructured
        val a = value(sa)
        val b = value(sb)
        val r = value(sr)
        val op = operation(sign)
        return if (a == null || b == null || r == null) null else receipts.firstOrNull { rc ->
            rc.operation == op && rc.result.compareTo(r) == 0 &&
                ((rc.a.compareTo(a) == 0 && rc.b.compareTo(b) == 0) ||
                    (op in setOf("add", "multiply") && rc.a.compareTo(b) == 0 && rc.b.compareTo(a) == 0))
        }
    }

    /** True when the sentence has the form of an expression "a op b = c" (matched to a receipt or not). */
    fun isExpression(sentence: String) = EXPRESSION.matches(CitedAnswerVerifier.stripMarkers(sentence).trim())

    /** Results whose two operands both appear, by value, among [evidence] (figures of the cited quotes). */
    fun boundResults(receipts: List<Receipt>, evidence: Collection<String>): Set<BigDecimal> {
        val values = evidence.mapNotNull(::value)
        return receipts.filter { rc -> values.any { it.compareTo(rc.a) == 0 } && values.any { it.compareTo(rc.b) == 0 } }
            .map { it.result }.toSet()
    }

    fun contains(results: Set<BigDecimal>, token: String) = value(token)?.let { v -> results.any { it.compareTo(v) == 0 } } == true
}
