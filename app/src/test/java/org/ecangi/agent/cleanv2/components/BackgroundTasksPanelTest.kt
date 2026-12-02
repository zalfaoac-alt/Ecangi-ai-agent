package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.iaaa.execution.ExecutionStore
import org.ecangi.agent.iaaa.execution.ResearchStep
import org.ecangi.agent.iaaa.execution.ResearchTasks
import org.ecangi.agent.iaaa.execution.TaskMachine
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class BackgroundTasksPanelTest {
    @get:Rule val folder = TemporaryFolder()

    private fun task(state: TaskMachine.State, goal: String = state.name) = ExecutionStore.Task(
        state.name, goal, "", state,
        listOf(ExecutionStore.Step("s1", goal, ResearchStep.TOOL, "{\"instruction\":\"$goal\"}", "check")))

    @Test fun incompletePanelExcludesCompletedAndCancelledTasks() {
        val list = TaskMachine.State.values().map { task(it) }
        assertEquals(TaskMachine.State.values().filter { it != TaskMachine.State.COMPLETED && it != TaskMachine.State.CANCELLED }
            .map { it.name }.toSet(), incompleteTasks(list).map { it.id }.toSet())
        assertEquals(listOf("COMPLETED"), completedTasks(list).map { it.id })
        assertEquals(listOf("CANCELLED"), cancelledTasks(list).map { it.id })
    }

    @Test fun deletionRequiresExplicitConfirmation() {
        assertNull(approvedDeletionId("task-1", false))
        assertNull(approvedDeletionId(null, true))
        assertEquals("task-1", approvedDeletionId("task-1", true))
    }

    @Test fun backgroundWorkNeverLocksConversationInputOrNormalStop() {
        val running = listOf(task(TaskMachine.State.RUNNING))
        assertFalse(conversationBusy(false, running))
        assertTrue(conversationBusy(true, running))
        var normalStops = 0
        stopNormalConversation { normalStops++ }
        assertEquals(1, normalStops)
    }

    @Test fun stoppedResearchTaskIsListedAsCancelledWithItsTitle() {
        val store = ExecutionStore(File(folder.root, "tasks.json")) { 1_700_000_000_000L }
        val created = ResearchTasks.create(store, "original first line\noriginal second line")
        assertTrue(ResearchTasks.stop(store, created.id))
        val cancelled = cancelledTasks(ResearchTasks.all(store))
        assertEquals(1, cancelled.size)
        assertEquals("original first line", taskTitle(cancelled.single()))
        assertTrue(incompleteTasks(ResearchTasks.all(store)).isEmpty())
    }

    @Test fun stopFeedbackOnlyAppearsAfterSuccessfulStop() {
        assertNull(stopFeedback(false))
        assertEquals("تم إيقاف المهمة", stopFeedback(true))
    }

    @Test fun timestampLabelUsesStoredCompletionNotCurrentTime() {
        val first = completedAtLabel(1_700_000_000_000L)
        assertNotNull(first)
        assertEquals(first, completedAtLabel(1_700_000_000_000L))
        assertNotEquals(first, completedAtLabel(1_700_000_600_000L))
        assertNull(completedAtLabel(null))
    }

    @Test fun checkpointRendersCompletionTimeButNotChatTimestamp() {
        assertFalse(checkpointShowsChatTimestamp())
        assertFalse(shouldShowTimestamp(checkpointShowsChatTimestamp()))
        assertNotNull(completedAtLabel(1_700_000_000_000L))
    }
}
