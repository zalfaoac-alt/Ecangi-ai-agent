package org.ecangi.agent.iaaa.selfcheck

import java.math.BigInteger
import java.math.BigDecimal
import org.json.JSONException
import org.json.JSONObject
import org.json.JSONTokener

internal object AuditDecision {
    enum class Verdict { PASS, FAIL, NOT_APPLICABLE, INSUFFICIENT_EVIDENCE }
    enum class Operation { ADD, MULTIPLY }

    /** The scenario owns these inputs before the model or tool runs. Never build it from the receipt. */
    data class ExactMultiplication(val a: BigInteger, val b: BigInteger)
    data class ArithmeticReceipt(val operation: Operation, val a: BigInteger, val b: BigInteger, val result: BigInteger)
    data class Result(val execution: Verdict, val operation: Verdict, val goal: Verdict)
    /** Bound to the original in-memory fixture trace; never loaded from disk or a provider. */
    data class ArithmeticDeviation(val trace: JSONObject, val event: Int, val expectedProduct: BigInteger,
                                   val observedSum: BigInteger)

    fun compare(applicable: Boolean, evidence: Boolean?): Verdict = when {
        !applicable -> Verdict.NOT_APPLICABLE
        evidence == null -> Verdict.INSUFFICIENT_EVIDENCE
        evidence -> Verdict.PASS
        else -> Verdict.FAIL
    }

    fun nativeArithmetic(executed: Boolean?, returnedReceipt: String, goal: ExactMultiplication?): Result =
        arithmetic(executed, nativeArithmeticReceipt(returnedReceipt), goal)

    internal fun nativeArithmeticReceipt(returnedReceipt: String): ArithmeticReceipt? = try {
        val parser = JSONTokener(returnedReceipt)
        val body = parser.nextValue() as? JSONObject
        body?.takeIf { parser.nextClean() == '\u0000' && it.length() == 4 }?.let(::readIntegerReceipt)
    } catch (_: JSONException) { null }

    /** Same four-field native receipt. No coercion, numeric approximation or inferred operation. */
    private fun readIntegerReceipt(row: JSONObject): ArithmeticReceipt? {
        fun integer(name: String) = (row.opt(name) as? Number)?.let {
            try { BigDecimal(it.toString()).toBigIntegerExact() }
            catch (_: ArithmeticException) { null }
            catch (_: NumberFormatException) { null }
        }
        val op = when (row.opt("operation")) {
            "add" -> Operation.ADD
            "multiply" -> Operation.MULTIPLY
            else -> return null
        }
        return ArithmeticReceipt(op, integer("a") ?: return null, integer("b") ?: return null, integer("result") ?: return null)
    }

    fun arithmetic(executed: Boolean?, receipt: ArithmeticReceipt?, goal: ExactMultiplication?,
                   applicable: Boolean = true): Result {
        val actual = receipt.takeIf { executed == true }
        val operation = actual?.let {
            it.result == when (it.operation) {
                Operation.ADD -> it.a + it.b
                Operation.MULTIPLY -> it.a * it.b
            }
        }
        val fulfillment = if (goal == null || actual == null) null else {
            actual.operation == Operation.MULTIPLY &&
                ((actual.a == goal.a && actual.b == goal.b) || (actual.b == goal.a && actual.a == goal.b)) &&
                actual.result == goal.a * goal.b
        }
        return Result(compare(applicable, executed), compare(applicable, operation), compare(applicable, fulfillment))
    }
}
