package org.ecangi.agent

import org.junit.Assert.*
import org.junit.Test

class UnifiedStateMachineTest {
    @Test fun legalTaskTransitions() {
        UnifiedStateMachine.requireTransition(TaskState.QUEUED, TaskState.RUNNING)
        UnifiedStateMachine.requireTransition(TaskState.RUNNING, TaskState.COMPLETED)
        UnifiedStateMachine.requireTransition(TaskState.RUNNING, TaskState.FAILED)
        UnifiedStateMachine.requireTransition(TaskState.RUNNING, TaskState.QUEUED)
    }
    @Test fun illegalTransitionsRejected() {
        for (from in TaskState.values()) for (to in TaskState.values()) {
            val permitted = (from == TaskState.QUEUED && to == TaskState.RUNNING) ||
                (from == TaskState.RUNNING && to in setOf(TaskState.COMPLETED, TaskState.FAILED, TaskState.QUEUED))
            if (!permitted) {
                try { UnifiedStateMachine.requireTransition(from, to); fail("Accepted $from -> $to") }
                catch (_: IllegalArgumentException) { }
            }
        }
    }
    @Test fun writeVerificationRejectsMismatch() {
        UnifiedStateMachine.requireVerifiedWrite("expected", "expected", "test")
        try {
            UnifiedStateMachine.requireVerifiedWrite("expected", "corrupt", "test")
            fail("Mismatch accepted")
        } catch (_: IllegalStateException) { }
    }
}
