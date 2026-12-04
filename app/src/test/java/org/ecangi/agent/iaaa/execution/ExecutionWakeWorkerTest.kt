package org.ecangi.agent.iaaa.execution

import org.ecangi.agent.iaaa.execution.TaskMachine.State
import org.junit.Assert.*
import org.junit.Test

class ExecutionWakeWorkerTest {
    @Test fun slotsNeverFireEarlyAndTheirNamesNeverAliasAcrossLanes() {
        assertEquals(2_000L, ExecutionWakeWorker.slot(1_001L))
        assertEquals(2_000L, ExecutionWakeWorker.slot(1_999L))
        assertEquals(2_000L, ExecutionWakeWorker.slot(2_000L))
        val clock = ExecutionWakeWorker.workName(2_000L, false)
        val network = ExecutionWakeWorker.workName(2_000L, true)
        assertNotEquals(clock, network)
        assertNotEquals(clock, ExecutionWakeWorker.workName(9_000L, false))
        assertNotEquals(ExecutionTasks.WORK, ExecutionTasks.WORK_NOW)
        assertNotEquals(ExecutionTasks.WORK_NOW, clock)
    }

    @Test fun networkRecheckDoesNotHideLaterClockRetryAndDependentDoesNotCountAsReady() {
        val now = 100_000L
        val retry = ExecutionStore.Task("retry", "retry", "", State.RETRYING, emptyList(),
            retryAt = now + ExecutionTasks.RESOURCE_WAIT + 5_000L)
        val network = ExecutionStore.Task("network", "network", "", State.WAITING_FOR_RESOURCE,
            listOf(ExecutionStore.Step("s", "research", "web_search", "{}", "", output = "NO_NETWORK")))
        val dependent = ExecutionStore.Task("child", "child", "", State.QUEUED, emptyList(),
            priority = TaskOrder.HIGH, dependsOn = listOf(retry.id))
        assertEquals(listOf(ExecutionTasks.Wake(ExecutionTasks.RESOURCE_WAIT + 5_000L, false),
            ExecutionTasks.Wake(ExecutionTasks.RESOURCE_WAIT, true)),
            ExecutionTasks.nextWakes(listOf(retry, network, dependent), now))
        val urgent = dependent.copy(id = "urgent", dependsOn = emptyList())
        assertTrue(ExecutionTasks.Wake(0, false) in ExecutionTasks.nextWakes(listOf(retry, network, dependent, urgent), now))
    }

    @Test fun waitingForStorageUsesClockEvenWhenNetworkIsUnavailable() {
        val now = 400_000L
        val storage = ExecutionStore.Task("storage", "save", "", State.WAITING_FOR_RESOURCE,
            listOf(ExecutionStore.Step("s", "save", "save_to_file", "{}", "", output = "ENOSPC")),
            updated = now - 1_000L)
        assertEquals(listOf(ExecutionTasks.Wake(RetryPolicy.RECHECK_MILLIS - 1_000L, false)),
            ExecutionTasks.nextWakes(listOf(storage), now))
    }

}
