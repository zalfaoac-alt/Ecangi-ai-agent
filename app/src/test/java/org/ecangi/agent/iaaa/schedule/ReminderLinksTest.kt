package org.ecangi.agent.iaaa.schedule

import org.ecangi.agent.iaaa.execution.ExecutionStore
import org.ecangi.agent.iaaa.execution.TaskMachine
import org.ecangi.agent.iaaa.projects.ProjectStore
import org.ecangi.agent.iaaa.promises.CommitmentActor
import org.ecangi.agent.iaaa.promises.CommitmentChange
import org.ecangi.agent.iaaa.promises.CommitmentStage
import org.ecangi.agent.iaaa.promises.CommitmentTrack
import org.ecangi.agent.iaaa.promises.PromiseKind
import org.ecangi.agent.iaaa.promises.PromiseRecord
import org.ecangi.agent.iaaa.promises.PromiseStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReminderLinksTest {
    private val reminder = ScheduleStore.Entry("r1", false, "2027-01-04T09:00", "x", created = 100)
    private val promise = PromiseRecord("p1", PromiseKind.OWED_BY_OWNER, "n", "a@example.com", "send", null,
        "t", "m", "q", 1, reminderHistory = mapOf("2027-01-04T09:00" to "r1"))
    private fun task(state: TaskMachine.State) =
        ReminderLinks.Things(tasks = listOf(ExecutionStore.Task("t1", "g", "o", state,
            if (state == TaskMachine.State.COMPLETED) listOf(
                ExecutionStore.Step("verified", "fixture", "synthetic", "{}", "proof",
                state = ExecutionStore.StepState.DONE, verified = true)) else emptyList())))
    private fun action(state: ProjectStore.ActionState, project: ProjectStore.Status = ProjectStore.Status.ACTIVE) =
        ReminderLinks.Things(projects = listOf(ProjectStore.Project("j", "n", "o", "s", 
            ProjectStore.Stage.DRAFT, project, listOf(ProjectStore.Entry("a1", "action", "call", 1, state = state)),
            emptyList(), 1)))

    @Test fun aPromiseKnowsItsReminderAndEndsItWhenKept() {
        assertEquals("promise:p1", ReminderLinks.about(reminder, listOf(promise)))
        fun over(p: PromiseRecord) = ReminderLinks.finished(reminder, ReminderLinks.Things(promises = listOf(p)))
        assertFalse(over(promise))
        assertTrue(over(promise.copy(status = PromiseStatus.DONE)))
        assertTrue(over(promise.copy(status = PromiseStatus.DISMISSED)))
    }

    @Test fun aRepeatingPromiseEndsOnlyTheRemindersOfTheRoundThatWasKept() {
        val kept = promise.copy(track = CommitmentTrack(history = listOf(
            CommitmentChange(2, 200, CommitmentStage.FULFILLED, CommitmentActor.OWNER))))
        assertTrue(ReminderLinks.finished(reminder, ReminderLinks.Things(promises = listOf(kept))))
        assertFalse(ReminderLinks.finished(reminder.copy(created = 300), ReminderLinks.Things(promises = listOf(kept))))
    }

    @Test fun aFinishedTaskOrActionEndsItsReminder() {
        val task = reminder.copy(about = "task:t1")
        assertTrue(ReminderLinks.finished(task, task(TaskMachine.State.COMPLETED)))
        assertTrue(ReminderLinks.finished(task, task(TaskMachine.State.CANCELLED)))
        assertFalse(ReminderLinks.finished(task, task(TaskMachine.State.FAILED)))
        val action = reminder.copy(about = "action:a1")
        assertFalse(ReminderLinks.finished(action, action(ProjectStore.ActionState.PLANNED)))
        assertTrue(ReminderLinks.finished(action, action(ProjectStore.ActionState.EXECUTED)))
        assertTrue(ReminderLinks.finished(action, action(ProjectStore.ActionState.PLANNED, ProjectStore.Status.CLOSED)))
    }

    @Test fun whatCannotBeReadNeverStopsAReminder() {
        listOf("", "task:gone", "action:gone", "promise:gone", "other:1").forEach {
            assertFalse(it, ReminderLinks.finished(reminder.copy(about = it), ReminderLinks.Things()))
        }
    }

    @Test fun aReminderIsTiedOnlyToSomethingThatExists() {
        assertTrue(ReminderLinks.known("task:t1", task(TaskMachine.State.RUNNING)))
        assertTrue(ReminderLinks.known("action:a1", action(ProjectStore.ActionState.PLANNED)))
        assertTrue(ReminderLinks.known("promise:p1", ReminderLinks.Things(promises = listOf(promise))))
        listOf("t1", "task:none", "note:a1").forEach {
            assertFalse(it, ReminderLinks.known(it, task(TaskMachine.State.RUNNING)))
        }
    }

    /** Dot, NTF-R3: a single reminder that rang is off, but its subject can still end it. */
    @Test fun aReminderThatRangIsLookedAtAlsoWhenARestartTookItsNoticeAway() {
        val rang = ReminderDelivery.settled(reminder, ReminderDelivery.POSTED,
            java.time.LocalDateTime.parse("2027-01-04T09:00:05"))
        assertFalse(rang.enabled)
        assertTrue(Occasions.live(rang))
        assertFalse(Occasions.live(rang.copy(offer = "")))
        assertFalse(Occasions.live(reminder.copy(daily = true)))
    }

    @Test fun anExecutedButUnverifiedTaskCannotSilentlyDismissItsReminder() {
        val entry = reminder.copy(about = "task:t1")
        val step = ExecutionStore.Step("step", "fixture", "synthetic", "{}", "proof",
            state = ExecutionStore.StepState.EXECUTED, verified = null)
        val unverified = ExecutionStore.Task("t1", "g", "o", TaskMachine.State.COMPLETED, listOf(step))
        assertFalse(ReminderLinks.finished(entry, ReminderLinks.Things(tasks = listOf(unverified))))
        assertFalse(ReminderLinks.finished(entry, ReminderLinks.Things(
            tasks = listOf(unverified.copy(steps = emptyList())))))
        assertTrue(ReminderLinks.finished(entry, ReminderLinks.Things(
            tasks = listOf(unverified.copy(resultConfirmed = true)))))
        val exact = unverified.copy(steps = listOf(step.copy(state = ExecutionStore.StepState.DONE, verified = true)))
        assertTrue(ReminderLinks.finished(entry, ReminderLinks.Things(tasks = listOf(exact))))
    }

}
