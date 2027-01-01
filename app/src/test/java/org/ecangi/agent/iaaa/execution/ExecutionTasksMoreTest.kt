package org.ecangi.agent.iaaa.execution

import org.ecangi.agent.cleanv2.speaking
import org.ecangi.agent.iaaa.execution.TaskMachine.State
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExecutionTasksMoreTest {
    private fun said(t: ExecutionStore.Task) = speaking("ar") { ExecutionTasks.message(t) }

    private fun step(state: ExecutionStore.StepState = ExecutionStore.StepState.PENDING, verified: Boolean? = null) =
        ExecutionStore.Step("s", "step title", "web_search", "{}", "c", state = state, verified = verified)

    private fun task(state: State, steps: List<ExecutionStore.Step> = listOf(step()), goal: String = "goal text") =
        ExecutionStore.Task("id-$state", goal, "o", state, steps)

    @Test fun emptyTaskListHasNoWake() {
        assertNull(ExecutionTasks.nextWake(emptyList(), 0))
    }

    @Test fun aVerifyingTaskWakesAtOnce() {
        assertEquals(ExecutionTasks.Wake(0, false), ExecutionTasks.nextWake(listOf(task(State.VERIFYING)), 100))
    }

    @Test fun aDeadlineAloneWakesOnce() {
        val t = task(State.WAITING_FOR_APPROVAL).copy(deadline = 5_000)
        assertEquals(ExecutionTasks.Wake(4_000, false), ExecutionTasks.nextWake(listOf(t), 1_000))
        assertNull(ExecutionTasks.nextWake(listOf(t), 6_000))
    }

    @Test fun aFinishedTaskDeadlineIsIgnored() {
        val t = task(State.COMPLETED).copy(deadline = 5_000)
        assertNull(ExecutionTasks.nextWake(listOf(t), 1_000))
    }

    @Test fun resourceWaitIsNetworkBoundOnlyWhenItComesFirst() {
        val waiting = task(State.WAITING_FOR_RESOURCE)
        val soonRetry = task(State.RETRYING).copy(retryAt = 2_000)
        val lateRetry = task(State.RETRYING).copy(retryAt = ExecutionTasks.RESOURCE_WAIT * 2)
        assertEquals(ExecutionTasks.Wake(2_000, false), ExecutionTasks.nextWake(listOf(waiting, soonRetry), 0))
        assertEquals(ExecutionTasks.Wake(ExecutionTasks.RESOURCE_WAIT, true),
            ExecutionTasks.nextWake(listOf(waiting, lateRetry), 0))
    }

    @Test fun aStaleRunningLeaseIsBoundedBelowByZero() {
        val running = task(State.RUNNING).copy(leaseAt = 0)
        val wake = ExecutionTasks.nextWake(listOf(running), TaskRunner.STALE_LEASE * 3)
        assertEquals(ExecutionTasks.Wake(0, false), wake)
    }

    @Test fun cancelledDependentIsExplainedButPlainCancelIsSilent() {
        assertNull(said(task(State.CANCELLED)))
        val dependent = task(State.CANCELLED).copy(goalId = "g1", dependsOn = listOf("a"))
        assertTrue(said(dependent)!!.contains("لم تبدأ"))
        assertNull(said(task(State.CANCELLED).copy(goalId = "", dependsOn = listOf("a"))))
        assertNull(said(task(State.CANCELLED).copy(goalId = "g1")))
    }

    @Test fun pausedAndUnknownOutcomeAreAnnounced() {
        assertTrue(said(task(State.PAUSED))!!.contains("متوقفة"))
        val unknown = said(task(State.OUTCOME_UNKNOWN))!!
        assertTrue(unknown, unknown.contains("step title"))
        assertTrue(unknown, unknown.contains("لن أعيدها"))
    }

    @Test fun failedCountsDoneAndExecutedSteps() {
        val steps = listOf(step(ExecutionStore.StepState.DONE), step(ExecutionStore.StepState.EXECUTED),
            step(ExecutionStore.StepState.FAILED))
        val text = said(task(State.FAILED, steps))!!
        assertTrue(text, text.contains("2 من 3"))
    }

    @Test fun longGoalsAreCutInMessages() {
        val long = "g".repeat(200)
        val text = said(task(State.PAUSED, goal = long))!!
        assertTrue(text.contains("g".repeat(60)))
        assertTrue(!text.contains("g".repeat(61)))
    }

    @Test fun otherStatesSayNothing() {
        listOf(State.CREATED, State.PLANNED, State.QUEUED, State.RUNNING, State.RETRYING, State.VERIFYING,
            State.WAITING_FOR_RESOURCE).forEach { assertNull(it.name, said(task(it))) }
        assertNotNull(said(task(State.WAITING_FOR_APPROVAL)))
    }
}
