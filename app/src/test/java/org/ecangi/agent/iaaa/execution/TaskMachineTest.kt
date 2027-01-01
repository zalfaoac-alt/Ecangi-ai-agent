package org.ecangi.agent.iaaa.execution

import org.ecangi.agent.iaaa.execution.TaskMachine.Event
import org.ecangi.agent.iaaa.execution.TaskMachine.State
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskMachineTest {
    private fun run(vararg events: Event): State? = events.fold(State.CREATED as State?) { s, e ->
        s?.let { TaskMachine.next(it, e) } }

    @Test fun aNormalTaskGoesFromPlanToVerifiedResult() {
        assertEquals(State.COMPLETED, run(Event.PLAN_READY, Event.QUEUE, Event.START, Event.STEP_DONE, Event.START,
            Event.ALL_DONE, Event.VERIFIED))
        assertEquals(State.COMPLETED, run(Event.PLAN_READY, Event.NEEDS_APPROVAL, Event.APPROVED, Event.START,
            Event.ALL_DONE, Event.VERIFIED))
    }

    @Test fun nothingRunsWithoutHisApproval() {
        assertNull(TaskMachine.next(State.WAITING_FOR_APPROVAL, Event.START))
        assertNull(TaskMachine.next(State.PLANNED, Event.START))
        assertEquals(State.CANCELLED, TaskMachine.next(State.WAITING_FOR_APPROVAL, Event.DENIED))
        // pause + resume must not skip his approval
        assertNull(TaskMachine.next(State.WAITING_FOR_APPROVAL, Event.PAUSE))
    }

    @Test fun finishedTasksNeverComeBack() {
        for (s in listOf(State.COMPLETED, State.FAILED, State.CANCELLED)) for (e in Event.values()) assertNull("$s $e",
            TaskMachine.next(s, e))
    }

    @Test fun everyLiveTaskCanBeCancelledAndPausedOnesOnlyResume() {
        State.values().filterNot { it.terminal }.forEach {
            val expected = if (it == State.OUTCOME_UNKNOWN) State.OUTCOME_UNKNOWN else State.CANCELLED
            assertEquals(expected, TaskMachine.next(it, Event.CANCEL)) }
        assertEquals(State.QUEUED, TaskMachine.next(State.PAUSED, Event.RESUME))
        assertNull(TaskMachine.next(State.PAUSED, Event.START))
        assertNull(TaskMachine.next(State.PAUSED, Event.RETRY_DUE))
        assertNull(TaskMachine.next(State.PAUSED, Event.RESOURCE_BACK))
    }

    @Test fun failuresWaitRetryOrStop() {
        assertEquals(State.QUEUED, run(Event.PLAN_READY, Event.QUEUE, Event.START, Event.TRANSIENT_ERROR,
            Event.RETRY_DUE))
        assertEquals(State.QUEUED, run(Event.PLAN_READY, Event.QUEUE, Event.START, Event.RESOURCE_MISSING,
            Event.RESOURCE_BACK))
        assertEquals(State.FAILED, run(Event.PLAN_READY, Event.QUEUE, Event.START, Event.GIVE_UP))
        // app killed mid-step
        assertEquals(State.QUEUED, run(Event.PLAN_READY, Event.QUEUE, Event.START, Event.LEASE_LOST))
        assertEquals(State.FAILED, run(Event.PLAN_READY, Event.QUEUE, Event.START, Event.ALL_DONE, Event.VERIFY_FAILED))
    }

    @Test fun restartPicksUpOnlyWorkThatWasUnderway() {
        assertTrue(TaskMachine.resumeAfterRestart(State.RUNNING));
            assertTrue(TaskMachine.resumeAfterRestart(State.RETRYING))
        assertFalse(TaskMachine.resumeAfterRestart(State.PAUSED));
            assertFalse(TaskMachine.resumeAfterRestart(State.WAITING_FOR_APPROVAL))
    }
}
