package org.ecangi.agent.iaaa.execution

import org.ecangi.agent.iaaa.execution.TaskMachine.State
import org.junit.Assert.*
import org.junit.Test

class ExecutionTasksTest {
    private fun t(state: State, retryAt: Long? = null) = ExecutionStore.Task("t$state$retryAt", "قارن التلفونات", "o", state,
        listOf(ExecutionStore.Step("s", "ابحث", "web_search", "{}", StepCheckPolicy.SEARCH)), retryAt = retryAt)

    @Test fun cancellationOfATaskWithDependenciesDoesNotInventTheReason() {
        val task = ExecutionStore.Task("after", "synthetic", "owner", TaskMachine.State.CANCELLED,
            emptyList(), goalId = "goal", dependsOn = listOf("before"))
        fun cancelledFor(reason: String) = task.copy(audit = listOf(ExecutionStore.AuditEvent(1L,
            TaskMachine.Event.CANCEL.name, TaskMachine.State.OUTCOME_UNKNOWN.name, TaskMachine.State.CANCELLED.name, reason)))
        org.junit.Assert.assertTrue(ExecutionTasks.message(cancelledFor("owner requested cancellation"))!!.contains("تم إلغاء"))
        org.junit.Assert.assertFalse(ExecutionTasks.message(cancelledFor("owner requested cancellation"))!!.contains("تعتمد"))
        org.junit.Assert.assertTrue(ExecutionTasks.message(cancelledFor(ExecutionTasks.BLOCKED_DEPENDENCY_NOTICE))!!.contains("تعتمد"))
    }

    @Test fun theWorkerWakesOnlyWhenThereIsSomethingToDo() {
        assertNull(ExecutionTasks.nextWake(listOf(t(State.PAUSED), t(State.WAITING_FOR_APPROVAL), t(State.COMPLETED)), 0))
        assertEquals(ExecutionTasks.Wake(0, false), ExecutionTasks.nextWake(listOf(t(State.QUEUED), t(State.RETRYING, 500)), 0))
        assertEquals(ExecutionTasks.Wake(500, false), ExecutionTasks.nextWake(listOf(t(State.RETRYING, 900), t(State.RETRYING, 500)), 0))
    }

    @Test fun aMissingResourceNeverMakesItSpin() {
        val w = ExecutionTasks.nextWake(listOf(t(State.WAITING_FOR_RESOURCE)), 0)!!
        assertEquals(ExecutionTasks.RESOURCE_WAIT, w.delayMillis); assertTrue(w.network)
        assertEquals(ExecutionTasks.Wake(1000, false), ExecutionTasks.nextWake(listOf(t(State.WAITING_FOR_RESOURCE), t(State.RETRYING, 1000)), 0))
    }

    @Test fun heIsToldWhatNeedsHimAndWhatFinished() {
        assertTrue(ExecutionTasks.message(t(State.WAITING_FOR_APPROVAL))!!.contains("تنتظر موافقتك أو وجودك على الهاتف: ابحث"))
        val verified = t(State.COMPLETED).let { it.copy(steps = it.steps.map { s -> s.copy(state = ExecutionStore.StepState.DONE, verified = true,
            output = """{"results":[{"url":"https://example.org/proof"}]}""") }) }
        assertTrue(ExecutionTasks.message(verified)!!.contains("تم التحقق"))
        assertTrue(ExecutionTasks.message(t(State.AWAITING_CONFIRMATION))!!.contains("تنتظر تأكيدك"))   // never "complete" without proof
        assertTrue(ExecutionTasks.message(t(State.FAILED))!!.contains("0 من 1"))
        assertNull(ExecutionTasks.message(t(State.RUNNING)))
    }

    @Test fun aStepCutShortIsLookedAtAgainOnceItsLeaseIsStale() {
        val running = t(State.RUNNING).copy(leaseAt = 1_000)
        assertEquals(ExecutionTasks.Wake(1_000 + TaskRunner.STALE_LEASE - 5_000, false), ExecutionTasks.nextWake(listOf(running), 5_000))
    }

    /** GPT audit T7-006/005: a task waiting for an earlier one does not wake the worker; a deadline does, once. */
    @Test fun dependentsDoNotSpinAndDeadlinesWake() {
        val first = ExecutionStore.Task("a", "g", "o", State.WAITING_FOR_APPROVAL, emptyList())
        val second = ExecutionStore.Task("b", "g", "o", State.QUEUED, emptyList(), dependsOn = listOf("a"))
        assertNull(ExecutionTasks.nextWake(listOf(first, second), 0))
        assertEquals(ExecutionTasks.Wake(700, false), ExecutionTasks.nextWake(listOf(first, second.copy(deadline = 700)), 0))
    }
}
