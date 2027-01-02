package org.ecangi.agent.iaaa.cite

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal

/** C5 final closure (B): receipt parsing and expression matching (the production path is in C5FinalClosureTest). */
class ArithmeticReceiptsTest {
    @Test fun parsesTheToolsOwnOutputAndRejectsAnythingElse() {
        val r = ArithmeticReceipts.parse("""{"operation":"divide","a":10.0,"b":4.0,"result":2.5}""")
        assertNotNull(r); assertEquals("divide", r!!.operation); assertEquals(0, r.result.compareTo(BigDecimal("2.5")))
        assertNull(ArithmeticReceipts.parse("""{"operation":"divide","a":1,"b":0,"result":0}"""))
        assertNull(ArithmeticReceipts.parse("""{"operation":"add","a":1,"b":2,"result":"3"}"""))
        assertNull(ArithmeticReceipts.parse("""{"operation":"add","a":1,"b":2}"""))
        assertNull(ArithmeticReceipts.parse("[1,2,3]"))
    }

    @Test fun onlyAWholeMatchingExpressionIsShown() {
        val r = listOf(ArithmeticReceipts.Receipt("multiply", BigDecimal("2"), BigDecimal("3"), BigDecimal("6.0")))
        assertNotNull(ArithmeticReceipts.shown("2 × 3 = 6.", r))
        assertNotNull("commutative product", ArithmeticReceipts.shown("3 * 2 = 6", r))
        assertNull(ArithmeticReceipts.shown("2 + 3 = 6.", r))
        assertNull(ArithmeticReceipts.shown("So 2 × 3 = 6 cranes were idle at the port.", r))
        assertTrue(ArithmeticReceipts.isExpression("2 + 3 = 6."))
    }

    @Test fun receiptCannotClaimIntegerPrecisionTheCalculatorNeverProduced() {
        assertNull(ArithmeticReceipts.parse("""{"operation":"add","a":9007199254740993,"b":0,"result":9007199254740993}"""))
        assertNull(ArithmeticReceipts.parse("""{"operation":"add","a":9007199254740992,"b":0,"result":9007199254740993}"""))
        assertNotNull(ArithmeticReceipts.parse("""{"operation":"add","a":9007199254740992,"b":0,"result":9007199254740992}"""))
    }

    @Test fun allOperationsRequireExactTypedAndCompleteReceipts() {
        val values = listOf(Triple("add", 8, 12), Triple("subtract", 8, 4),
            Triple("multiply", 8, 32), Triple("divide", 8, 2))
        for ((op, a, result) in values) {
            val receipt = org.json.JSONObject().put("operation", op).put("a", a).put("b", 4).put("result", result)
            assertNotNull(op, ArithmeticReceipts.parse(receipt.toString()))
            assertNull(op, ArithmeticReceipts.parse(org.json.JSONObject(receipt.toString()).put("result", result + 1)
                .toString()))
            assertNull(op, ArithmeticReceipts.parse(org.json.JSONObject(receipt.toString()).put("extra", true)
                .toString()))
        }
    }

}
