package org.ecangi.agent.iaaa.execution

import org.ecangi.agent.iaaa.execution.TaskMachine.State
import org.junit.Assert.assertEquals
import org.junit.Test

class ExecutionWorkerTest {
    private fun t(state: State, retryAt: Long? = null) =
        ExecutionStore.Task("$state", "g", "o", state, emptyList(), retryAt = retryAt)

    @Test fun onlyWorkThatIsDueIsPickedUp() {
        val due = ExecutionWorker.due(listOf(t(State.QUEUED), t(State.RETRYING, 50), t(State.RETRYING, 500),
            t(State.PAUSED),
            t(State.WAITING_FOR_APPROVAL), t(State.VERIFYING), t(State.CANCELLED)), now = 100)
        assertEquals(listOf(State.QUEUED, State.RETRYING, State.VERIFYING), due.map { it.state })
        assertEquals(50L, due[1].retryAt)
    }
}
