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

    @Test fun mandatoryArithmeticToolIsDeclaredBeforeInferenceAndFinalWithoutToolIsRejected() = runTest {
        var sawRequiredToolInstruction = false
        val transport = object : ChatTransport {
            override fun ask(key: String, turns: JSONArray): String {
                sawRequiredToolInstruction = turns.toString().contains("MANDATORY VERIFIED TOOLS: arithmetic")
                return """{"type":"final","answer":"Remaining bottles: 61"}"""
            }
        }
        val result = loop(transport).run("test-key", "Calculate 12 times 8 minus 35", emptyList())
        assertTrue("Model must receive required tool instruction", sawRequiredToolInstruction)
        assertFalse("No arithmetic call means no verified result", result.succeeded)
        assertTrue(result.answer.contains("Required tools were not executed: arithmetic"))
    }

    @Test fun missingArithmeticToolTriggersOneRecoveryThenFailsClosed() = runTest {
        var calls = 0
        val transport = object : ChatTransport {
            override fun ask(key: String, turns: JSONArray): String {
                calls++
                if (calls == 2) assertTrue(turns.toString().contains("FINAL ANSWER REJECTED"))
                return """{"type":"final","answer":"61"}"""
            }
        }
        val result = loop(transport).run("test-key", "Calculate 12 times 8 minus 35", emptyList())
        assertFalse(result.succeeded)
        assertEquals(2, calls)
        assertTrue(result.answer.contains("Required tools were not executed: arithmetic"))
    }

    @Test fun ordinaryChatDoesNotReceiveMandatoryToolInstruction() = runTest {
        var sawRequiredToolInstruction = false
        val transport = object : ChatTransport {
            override fun ask(key: String, turns: JSONArray): String {
                sawRequiredToolInstruction = turns.toString().contains("MANDATORY VERIFIED TOOLS:")
                return """{"type":"final","answer":"Hello"}"""
            }
        }
        val result = loop(transport).run("test-key", "Hello", emptyList())
        assertTrue(result.succeeded)
        assertFalse(sawRequiredToolInstruction)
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
