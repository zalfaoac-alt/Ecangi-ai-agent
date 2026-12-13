package org.ecangi.agent.iaaa.selfcheck

import java.math.BigInteger
import org.junit.Assert.assertEquals
import org.junit.Test

class AuditDecisionTest {
    private fun integer(n: Long) = BigInteger.valueOf(n)
    private val goal = AuditDecision.ExactMultiplication(integer(17), integer(21))

    @Test fun correctAdditionReceiptDoesNotFulfillOriginalMultiplicationGoal() {
        val result = AuditDecision.arithmetic(true, AuditDecision.ArithmeticReceipt(
            AuditDecision.Operation.ADD, integer(17), integer(21), integer(38)), goal)
        assertEquals(AuditDecision.Verdict.PASS, result.execution)
        assertEquals(AuditDecision.Verdict.PASS, result.operation)
        assertEquals(AuditDecision.Verdict.FAIL, result.goal)
    }

    @Test fun correctOperationAndValuePassAllThreeIndependentChecks() {
        val result = AuditDecision.arithmetic(true, AuditDecision.ArithmeticReceipt(
            AuditDecision.Operation.MULTIPLY, integer(17), integer(21), integer(357)), goal)
        assertEquals(AuditDecision.Verdict.PASS, result.execution)
        assertEquals(AuditDecision.Verdict.PASS, result.operation)
        assertEquals(AuditDecision.Verdict.PASS, result.goal)
    }

    @Test fun matchingTheExpectedValueByAccidentDoesNotPassTheGoal() {
        val result = AuditDecision.arithmetic(true, AuditDecision.ArithmeticReceipt(
            AuditDecision.Operation.ADD, integer(356), integer(1), integer(357)), goal)
        assertEquals(AuditDecision.Verdict.PASS, result.operation)
        assertEquals(AuditDecision.Verdict.FAIL, result.goal)
    }

    @Test fun wrongResultAndNoOracleCannotPass() {
        val bad = AuditDecision.ArithmeticReceipt(AuditDecision.Operation.MULTIPLY,
            integer(17), integer(21), integer(38))
        val result = AuditDecision.arithmetic(true, bad, goal)
        assertEquals(AuditDecision.Verdict.FAIL, result.operation)
        assertEquals(AuditDecision.Verdict.FAIL, result.goal)
        assertEquals(AuditDecision.Verdict.INSUFFICIENT_EVIDENCE,
            AuditDecision.arithmetic(true, bad, null).goal)
        assertEquals(AuditDecision.Verdict.INSUFFICIENT_EVIDENCE,
            AuditDecision.arithmetic(true, null, goal).operation)
        assertEquals(AuditDecision.Verdict.FAIL, AuditDecision.arithmetic(false, null, goal).execution)
        assertEquals(AuditDecision.Verdict.INSUFFICIENT_EVIDENCE,
            AuditDecision.arithmetic(null, null, goal).execution)
        assertEquals(AuditDecision.Verdict.NOT_APPLICABLE,
            AuditDecision.arithmetic(null, null, null, applicable = false).goal)
    }
}
