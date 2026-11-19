package org.ecangi.agent.execution

import org.junit.Assert.*
import org.junit.Test

class TaskCompletionNotifierTest {
    @Test fun notificationsNeverContainPrivateTaskContent() {
        val states = listOf("FAILED", "AWAITING_APPROVAL", "VERIFIED_LOCAL",
            "EXECUTED_UNVERIFIED", "PARTIALLY_EXECUTED", "REPORTED", "CANCELLED")
        states.forEach { state ->
            val message = TaskCompletionNotifier.messageFor(state)
            assertTrue(message.contains("Ignacio") || message.contains("Task") ||
                message.contains("task"))
            assertFalse(message.contains("api_key"))
            assertFalse(message.contains("Message-ID"))
        }
    }
    @Test fun anExecutedUnverifiedToolIsNotClaimedVerified() {
        assertTrue(TaskCompletionNotifier.messageFor("EXECUTED_UNVERIFIED")
            .contains("Review verification"))
    }
}
