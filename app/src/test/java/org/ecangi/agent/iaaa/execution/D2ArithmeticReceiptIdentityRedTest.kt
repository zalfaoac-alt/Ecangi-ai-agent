package org.ecangi.agent.iaaa.execution

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

/** RED at fb6d24f: a correct number cannot repair contradictory receipt identity. */
class D2ArithmeticReceiptIdentityRedTest {
    @Test fun differentOperationWithSameResultDoesNotVerify() {
        val planned = args("multiply", 2, 2)
        val receipt = args("add", 2, 2).put("result", 4)
        assertEquals(StepVerifier.Status.FAILED, verdict(planned, receipt))
    }

    @Test fun differentOperandsWithSameResultDoNotVerify() {
        val planned = args("add", 2, 3)
        val receipt = args("add", 1, 4).put("result", 5)
        assertEquals(StepVerifier.Status.FAILED, verdict(planned, receipt))
    }

    @Test fun matchingIdentityAndResultStillVerify() {
        val planned = args("multiply", 2, 2)
        val receipt = args("multiply", 2, 2).put("result", 4)
        assertEquals(StepVerifier.Status.VERIFIED, verdict(planned, receipt))
    }

    private fun args(operation: String, a: Int, b: Int) =
        JSONObject().put("operation", operation).put("a", a).put("b", b)

    private fun verdict(planned: JSONObject, receipt: JSONObject) =
        StepVerifier.verify("arithmetic", true, receipt.toString(), planned).status
}
