package org.ecangi.agent

import org.junit.Assert.*
import org.junit.Test

class FastPathPolicyTest {
    @Test fun simpleMessagesAreEligible() {
        assertTrue(FastPathPolicy.eligible("Hello", null, emptySet()))
        assertTrue(FastPathPolicy.eligible("What is artificial intelligence?", null, emptySet()))
        assertTrue(FastPathPolicy.eligible("مرحبا", null, emptySet()))
    }
    @Test fun toolRequestsAndSensitiveQuestionsNeverBypassSwarm() {
        val blocked = listOf(
            "Calculate 12 times 8", "What is my address?", "What is the weather today?",
            "What is the current price?", "Explain medical treatment",
            "Hello send sms", "What is the latest news?", "ما هي الأسعار اليوم؟"
        )
        blocked.forEach { assertFalse(it, FastPathPolicy.eligible(it, null, emptySet())) }
        assertFalse(FastPathPolicy.eligible("Hello", "task-1", emptySet()))
        assertFalse(FastPathPolicy.eligible("Hello", null, setOf("arithmetic")))
    }
}
