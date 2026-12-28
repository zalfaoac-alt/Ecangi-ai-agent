package org.ecangi.agent.iaaa

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ArithmeticNativeToolTest {
    private val tool = ArithmeticNativeTool()

    @Test fun definitionIsCorrect() {
        assertEquals("arithmetic", tool.definition.name)
    }

    @Test fun addsTwoNumbers() = runBlocking {
        val out = JSONObject(tool.execute(
            JSONObject().put("operation", "add").put("a", 2).put("b", 3)
        ))
        assertEquals(5.0, out.optDouble("result", -1.0), 0.0001)
    }

    @Test fun subtractsTwoNumbers() = runBlocking {
        val out = JSONObject(tool.execute(
            JSONObject().put("operation", "subtract").put("a", 10).put("b", 4)
        ))
        assertEquals(6.0, out.optDouble("result", -1.0), 0.0001)
    }

    @Test fun multipliesTwoNumbers() = runBlocking {
        val out = JSONObject(tool.execute(
            JSONObject().put("operation", "multiply").put("a", 3).put("b", 4)
        ))
        assertEquals(12.0, out.optDouble("result", -1.0), 0.0001)
    }

    @Test fun dividesTwoNumbers() = runBlocking {
        val out = JSONObject(tool.execute(
            JSONObject().put("operation", "divide").put("a", 10).put("b", 2)
        ))
        assertEquals(5.0, out.optDouble("result", -1.0), 0.0001)
    }

    @Test fun divisionByZeroThrowsIllegalArgument() {
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                tool.execute(
                    JSONObject().put("operation", "divide").put("a", 10).put("b", 0)
                )
            }
        }
    }

    @Test fun integerPrecisionMustNotBeSilentlyLost() = runBlocking {
        val beyond = JSONObject("""{"operation":"add","a":9007199254740993,"b":0}""")
        val rounded = JSONObject("""{"operation":"add","a":9007199254740992,"b":1}""")
        assertTrue(runCatching { tool.execute(beyond) }.isFailure)
        assertTrue(runCatching { tool.execute(rounded) }.isFailure)
    }

}
