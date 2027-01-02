package org.ecangi.agent.iaaa.execution

import org.ecangi.agent.iaaa.execution.TaskMachine.State
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskOrderTest {
    private fun t(id: String, state: State = State.QUEUED, priority: Int = TaskOrder.NORMAL,
        deps: List<String> = emptyList(), deadline: Long? = null) =
        ExecutionStore.Task(id, "g", "o", state, listOf(step(state)), created = 0, priority = priority,
        dependsOn = deps, deadline = deadline)

    private fun step(state: State) = ExecutionStore.Step("s", "compute", "arithmetic", "{}", "result",
        if (state == State.COMPLETED) ExecutionStore.StepState.DONE else ExecutionStore.StepState.PENDING,
        verified = if (state == State.COMPLETED) true else null)

    @Test fun aTaskWaitsUntilEveryTaskBeforeItIsDone() {
        val a = t("a", State.RUNNING); val b = t("b", deps = listOf("a"))
        assertFalse(TaskOrder.ready(b, listOf(a, b)))
        assertTrue(TaskOrder.ready(b, listOf(t("a", State.COMPLETED), b)))
        assertEquals(emptyList<String>(), TaskOrder.order(listOf(b), listOf(a, b)).map { it.id })
    }

    @Test fun aCompletedMarkerWithoutAnyStepEvidenceDoesNotUnlockADependency() {
        val b = t("b", deps = listOf("a"))
        val missing = t("a", State.COMPLETED).copy(steps = emptyList())
        assertFalse(TaskOrder.ready(b, listOf(missing, b)))
    }

    @Test fun aFailedOrMissingDependencyBlocks() {
        val b = t("b", deps = listOf("a"))
        assertEquals("a", TaskOrder.blockedBy(b, listOf(t("a", State.FAILED), b)))
        assertEquals("a", TaskOrder.blockedBy(b, listOf(t("a", State.CANCELLED), b)))
        assertEquals("a", TaskOrder.blockedBy(b, listOf(b)))
        assertNull(TaskOrder.blockedBy(b, listOf(t("a", State.RETRYING), b)))
    }

    @Test fun priorityThenDeadlineThenAge() {
        val low = t("low", priority = TaskOrder.LOW); val late = t("late", deadline = 900).copy(created = 1)
        val soon = t("soon", deadline = 100).copy(created = 2); val old = t("old");
            val high = t("high", priority = TaskOrder.HIGH).copy(created = 9)
        val all = listOf(low, late, soon, old, high)
        assertEquals(listOf("high", "soon", "late", "old", "low"), TaskOrder.order(all, all).map { it.id })
    }

    @Test fun lowBatteryWaitsUnlessCharging() {
        assertFalse(TaskOrder.batteryOk(10, charging = false))
        assertTrue(TaskOrder.batteryOk(10, charging = true))
        assertTrue(TaskOrder.batteryOk(TaskOrder.LOW_BATTERY, charging = false))
        assertTrue(TaskOrder.batteryOk(-1, charging = false))   // unknown: not blocked
    }

    @Test fun loopsAreFound() {
        assertFalse(TaskOrder.hasCycle(listOf(emptyList(), listOf(0), listOf(0, 1))))
        assertTrue(TaskOrder.hasCycle(listOf(listOf(1), listOf(0))))
        assertTrue(TaskOrder.hasCycle(listOf(listOf(2), listOf(0), listOf(1))))
    }

    @Test fun priorityWords() {
        assertEquals(TaskOrder.HIGH, TaskOrder.priorityOf("عاجل"))
        assertEquals(TaskOrder.LOW, TaskOrder.priorityOf("low"))
        assertEquals(TaskOrder.NORMAL, TaskOrder.priorityOf(null))
    }

    /** GPT audit T7-002: a result without proof does not unblock until he confirms it. */
    @Test fun anUnprovenResultWaitsForHisConfirmation() {
        val unproven = ExecutionStore.Step("s", "open", "open_app", "{}", "c", ExecutionStore.StepState.EXECUTED)
        val a = t("a", State.COMPLETED).copy(steps = listOf(unproven)); val b = t("b", deps = listOf("a"))
        assertFalse(TaskOrder.ready(b, listOf(a, b)))
        assertEquals(listOf("a"), TaskOrder.awaitingConfirmation(b, listOf(a, b)).map { it.id })
        assertTrue(TaskOrder.ready(b, listOf(a.copy(resultConfirmed = true), b)))
        assertTrue(TaskOrder.ready(b, listOf(t("a", State.COMPLETED), b)))   // no unproven step
    }
}
