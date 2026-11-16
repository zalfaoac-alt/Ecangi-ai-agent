package org.ecangi.agent

import kotlinx.coroutines.test.runTest
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class AgentReasoningLoopResilienceTest {
    private class ScriptedTransport(private val responses: List<Any>) : ChatTransport {
        var calls = 0
        override fun ask(key: String, turns: JSONArray): String {
            val response = responses.getOrElse(calls++) { error("Unexpected inference request") }
            if (response is Exception) throw response
            return response as String
        }
    }

    private fun loop(transport: ChatTransport) =
        AgentReasoningLoop(transport, AgentToolRegistry(emptyList()))

    @Test fun nativeDeepSeekArithmeticUsesToolCallsAndToolRoleForTwoSteps() = runTest {
        val native = object : ChatTransport, NativeToolTransport {
            var calls = 0
            override fun ask(key: String, turns: JSONArray): String =
                error("Legacy JSON decision path must not be used")
            override fun completeNative(key: String, messages: JSONArray, tools: JSONArray, choice: String): org.json.JSONObject {
                assertEquals("auto", choice)
                assertEquals("arithmetic", tools.getJSONObject(0).getJSONObject("function").getString("name"))
                val index = calls++
                if (index > 0) {
                    val last = messages.getJSONObject(messages.length() - 1)
                    assertEquals("tool", last.getString("role"))
                    assertEquals("call-$index", last.getString("tool_call_id"))
                    assertEquals(if (index == 1) "96" else "61",
                        org.json.JSONObject(last.getString("content")).getString("result"))
                }
                if (index == 2) return org.json.JSONObject().put("role", "assistant").put("content", "61")
                val args = if (index == 0)
                    org.json.JSONObject().put("operation", "multiply").put("a", 12).put("b", 8)
                else org.json.JSONObject().put("operation", "subtract").put("a", 96).put("b", 35)
                return org.json.JSONObject().put("role", "assistant").put("content", org.json.JSONObject.NULL)
                    .put("tool_calls", JSONArray().put(org.json.JSONObject()
                        .put("id", "call-${index + 1}").put("type", "function")
                        .put("function", org.json.JSONObject().put("name", "arithmetic")
                            .put("arguments", args.toString()))))
            }
        }
        val loop = AgentReasoningLoop(native, AgentToolRegistry(listOf(ArithmeticTool())))
        val result = loop.run("test-key", "12 × 8 - 35", emptyList())
        assertTrue(result.answer, result.succeeded)
        assertEquals("61", result.answer)
        assertEquals(3, native.calls)
    }

    @Test fun contextTrimPreservesFirstAndLastTenMessages() {
        val original = (0..20).map { Message("user", "message-$it") }
        val trimmed = AgentReasoningLoop.trimContext(original)
        assertEquals(11, trimmed.size)
        assertEquals("message-0", trimmed.first().content)
        assertEquals("message-11", trimmed[1].content)
        assertEquals("message-20", trimmed.last().content)
    }

    @Test fun shortContextIsNotModified() {
        val original = (0..11).map { Message("user", "message-$it") }
        assertEquals(original, AgentReasoningLoop.trimContext(original))
    }

    @Test fun blankCredentialsAreRejectedBeforeInference() = runTest {
        val transport = ScriptedTransport(emptyList())
        assertThrows(IllegalArgumentException::class.java) {
            kotlinx.coroutines.runBlocking {
                loop(transport).run("", "Explain AI", emptyList())
            }
        }
        assertEquals(0, transport.calls)
    }

    @Test fun blankGoalIsRejectedBeforeInference() = runTest {
        val transport = ScriptedTransport(emptyList())
        assertThrows(IllegalArgumentException::class.java) {
            kotlinx.coroutines.runBlocking {
                loop(transport).run("test-key", " ", emptyList())
            }
        }
        assertEquals(0, transport.calls)
    }

    @Test fun validFinalDecisionTerminatesLoop() = runTest {
        val transport = ScriptedTransport(listOf("""{"type":"final","answer":"Completed"}"""))
        val result = loop(transport).run("test-key", "Explain AI", emptyList())
        assertTrue(result.succeeded)
        assertEquals("Completed", result.answer)
        assertEquals(1, transport.calls)
    }

    @Test fun malformedJsonCanBeRepairedWithoutToolExecution() = runTest {
        val transport = ScriptedTransport(listOf(
            "invalid response",
            """{"type":"final","answer":"Recovered"}"""
        ))
        val result = loop(transport).run("test-key", "Explain AI", emptyList())
        assertTrue(result.succeeded)
        assertEquals("Recovered", result.answer)
        assertEquals(2, transport.calls)
    }

    @Test fun repeatedMalformedJsonFailsClosed() = runTest {
        val transport = ScriptedTransport(listOf("invalid response", "still invalid"))
        val result = loop(transport).run("test-key", "Explain AI", emptyList())
        assertFalse(result.succeeded)
        assertTrue(result.answer.startsWith("Invalid JSON from model:"))
        assertEquals(2, transport.calls)
    }

    @Test fun transientNetworkErrorIsRetried() = runTest {
        val transport = ScriptedTransport(listOf(
            IOException("Temporary failure"),
            """{"type":"final","answer":"Recovered"}"""
        ))
        val result = loop(transport).run("test-key", "Explain AI", emptyList())
        assertTrue(result.succeeded)
        assertEquals("Recovered", result.answer)
        assertEquals(2, transport.calls)
    }

    @Test fun persistentNetworkFailureStopsAfterThreeAttempts() = runTest {
        val transport = ScriptedTransport(List(3) { IOException("Network unavailable") })
        val result = loop(transport).run("test-key", "Explain AI", emptyList())
        assertFalse(result.succeeded)
        assertTrue(result.answer.contains("Network error"))
        assertEquals(3, transport.calls)
    }

    @Test fun nonRetryableTransportFailureDoesNotRetry() = runTest {
        val transport = ScriptedTransport(listOf(IllegalArgumentException("Invalid request")))
        val result = loop(transport).run("test-key", "Explain AI", emptyList())
        assertFalse(result.succeeded)
        assertEquals(1, transport.calls)
    }

    @Test fun emptyFinalAnswerIsRejected() = runTest {
        val transport = ScriptedTransport(listOf("""{"type":"final","answer":""}"""))
        val result = loop(transport).run("test-key", "Explain AI", emptyList())
        assertFalse(result.succeeded)
        assertTrue("Empty final must produce a failure explanation", result.answer.isNotBlank())
    }

    @Test fun executionClaimWithoutVerifiedToolIsRejected() = runTest {
        val transport = ScriptedTransport(listOf(
            """{"type":"final","answer":"I saved your note"}"""
        ))
        val result = loop(transport).run("test-key", "Explain AI", emptyList())
        assertFalse(result.succeeded)
        assertTrue(result.answer.contains("unsupported execution claim"))
    }
}
