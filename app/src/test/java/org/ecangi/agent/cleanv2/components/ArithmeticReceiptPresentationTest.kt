package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.iaaa.execution.ExecutionStore
import org.junit.Assert.*
import org.junit.Test

class ArithmeticReceiptPresentationTest {
    private val verifiedAddition = ExecutionStore.Step(
        "step", "Multiply 17 by 21", "arithmetic",
        """{"operation":"add","a":17,"b":21}""", "compute",
        state = ExecutionStore.StepState.DONE, verified = true, output = """{"result":38}"""
    )

    @Test fun rendersExecutedArgumentsRatherThanTheGoalTitle() {
        assertEquals("17 + 21 = 38", verifiedArithmeticEquation(verifiedAddition))
    }

    @Test fun absentCorruptOrStaleVerificationCannotProduceAnEquation() {
        val v = verifiedAddition
        assertNull(verifiedArithmeticEquation(v.copy(verified = null)))
        assertNull(verifiedArithmeticEquation(v.copy(state = ExecutionStore.StepState.OUTCOME_UNKNOWN)))
        assertNull(verifiedArithmeticEquation(v.copy(output = """{"result":357}""")))
        assertNull(verifiedArithmeticEquation(v.copy(output = "invalid")))
    }

    @Test fun aFullReceiptMustAgreeWithDispatchedArguments() {
        assertEquals("17 + 21 = 38", verifiedArithmeticEquation(verifiedAddition.copy(output =
            """{"operation":"add","a":17,"b":21,"result":38}""")))
        // Same numerical result, different operand order: not the recorded dispatch.
        assertNull(verifiedArithmeticEquation(verifiedAddition.copy(output =
            """{"operation":"add","a":21,"b":17,"result":38}""")))
        assertNull(verifiedArithmeticEquation(verifiedAddition.copy(output =
            """{"operation":"add","result":38}""")))
    }
}
