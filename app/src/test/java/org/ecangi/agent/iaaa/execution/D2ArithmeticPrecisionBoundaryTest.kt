package org.ecangi.agent.iaaa.execution

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.ArithmeticNativeTool
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class D2ArithmeticPrecisionBoundaryTest {
    private val tool = ArithmeticNativeTool()
    private fun args(operation: String, a: String, b: String) =
        JSONObject("""{"operation":"$operation","a":$a,"b":$b}""")

    private suspend fun rejectsUnsafeRequest(input: JSONObject) {
        val attempt = runCatching { tool.execute(input) }
        assertTrue("Unsafe request $input returned ${attempt.getOrNull()}",
            attempt.exceptionOrNull() is IllegalArgumentException)
    }

    @Test fun anIntegerThatRoundsDuringConversionCannotProduceAVerifiedReceipt() = runBlocking<Unit> {
        val large = args("add", "9007199254740993", "0")
        val negative = args("subtract", "-9007199254740993", "0")
        rejectsUnsafeRequest(large)
        rejectsUnsafeRequest(negative)
        assertEquals(StepVerifier.Status.FAILED,
            StepVerifier.verify("arithmetic", true, """{"result":9007199254740992}""", large).status)
    }

    @Test fun safeOperandsMustNotProduceAnUnsafeIntegerResult() = runBlocking<Unit> {
        val input = args("add", "9007199254740991", "2")
        rejectsUnsafeRequest(input)
        assertEquals(StepVerifier.Status.FAILED,
            StepVerifier.verify("arithmetic", true, """{"result":9007199254740992}""", input).status)
        rejectsUnsafeRequest(args("multiply", "9007199254740991", "2"))
    }

    @Test fun exactBoundaryAndOrdinaryNegativeFractionRemainVerified() = runBlocking<Unit> {
        val boundary = args("add", "9007199254740990", "1")
        val fractional = args("divide", "-3", "2")
        for ((input, expected) in listOf(boundary to 9007199254740991.0, fractional to -1.5)) {
            val output = tool.execute(input)
            assertEquals(expected, JSONObject(output).getDouble("result"), 0.0)
            assertEquals(StepVerifier.Status.VERIFIED, StepVerifier.verify("arithmetic", true, output, input).status)
        }
    }

    @Test fun nonFiniteOverflowAndMalformedRequestsDoNotReturnAReceipt() = runBlocking<Unit> {
        for (input in listOf(args("divide", "1", "0"), args("multiply", "1.7976931348623157e308", "2"),
            args("add", "true", "1"), args("add", "null", "1"))) {
            assertTrue("unexpected receipt for $input", runCatching { tool.execute(input) }.isFailure)
        }
    }
}

