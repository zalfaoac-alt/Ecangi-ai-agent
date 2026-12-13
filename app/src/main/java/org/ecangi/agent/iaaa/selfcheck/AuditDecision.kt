package org.ecangi.agent.iaaa.selfcheck

import java.math.BigInteger

internal object AuditDecision {
    enum class Verdict { PASS, FAIL, NOT_APPLICABLE, INSUFFICIENT_EVIDENCE }
    enum class Operation { ADD, MULTIPLY }

    /** The scenario owns these inputs before the model or tool runs. Never build it from the receipt. */
    data class ExactMultiplication(val a: BigInteger, val b: BigInteger)
    data class ArithmeticReceipt(val operation: Operation, val a: BigInteger, val b: BigInteger, val result: BigInteger)
    data class Result(val execution: Verdict, val operation: Verdict, val goal: Verdict)

    fun compare(applicable: Boolean, evidence: Boolean?): Verdict = when {
        !applicable -> Verdict.NOT_APPLICABLE
        evidence == null -> Verdict.INSUFFICIENT_EVIDENCE
        evidence -> Verdict.PASS
        else -> Verdict.FAIL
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
