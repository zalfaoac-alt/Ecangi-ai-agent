package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.iaaa.BackgroundTaskStore
import org.ecangi.agent.iaaa.BackgroundTaskController
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import org.junit.Assert.*
import org.junit.Test

class BackgroundTasksPanelTest {
    @get:Rule val folder = TemporaryFolder()
    private fun task(state: BackgroundTaskStore.State) = BackgroundTaskStore.Task(
        state.name, state, listOf(BackgroundTaskStore.Step("step", "synthetic instruction")))

    @Test fun incompletePanelExcludesCompletedAndCancelledTasks() {
        val list = BackgroundTaskStore.State.values().map(::task)
        assertEquals(setOf("QUEUED", "RUNNING", "PAUSED"),
            incompleteTasks(list).map { it.id }.toSet())
        assertEquals(listOf("COMPLETED"), completedTasks(list).map { it.id })
    }

    @Test fun deletionRequiresExplicitConfirmation() {
        assertNull(approvedDeletionId("task-1", false))
        assertNull(approvedDeletionId(null, true))
        assertEquals("task-1", approvedDeletionId("task-1", true))
    }

    @Test fun screenStopCancelsRunningBackgroundTask() {
        val store = BackgroundTaskStore(folder.root)
        val cancelled = mutableListOf<String>()
        val scheduler = object : BackgroundTaskController.Scheduler {
            override fun enqueue(taskId: String, append: Boolean) { }
            override fun cancel(taskId: String) { cancelled += taskId }
            override fun isActive(taskId: String) = true
        }
        val controller = BackgroundTaskController(store, scheduler)
        val task = controller.create("step one\nstep two")
        requireNotNull(store.begin(task.id, "worker-1"))
        assertEquals(1, stopActiveTasks(controller, controller.all()))
        assertEquals(listOf(task.id), cancelled)
        assertEquals(BackgroundTaskStore.State.CANCELLED, store.get(task.id)!!.state)
        assertEquals(0, stopActiveTasks(controller, controller.all()))
    }
}
