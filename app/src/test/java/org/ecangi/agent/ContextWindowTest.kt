package org.ecangi.agent

import org.junit.Assert.assertEquals
import org.junit.Test

class ContextWindowTest {
    @Test fun trimsFifteenMessagesToElevenPreservingEndpoints() {
        val input = (0 until 15).map { Message(if (it == 0) "system" else "user", "message-$it") }
        val result = AgentReasoningLoop.trimContext(input)
        assertEquals(11, result.size)
        assertEquals(input.first(), result.first())
        assertEquals(input.last(), result.last())
        assertEquals(input.takeLast(10), result.drop(1))
    }
}
