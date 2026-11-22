package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.iaaa.BackgroundTaskStore
import org.junit.Assert.*
import org.junit.Test

class BackgroundTasksPanelTest {
    private fun task(state: BackgroundTaskStore.State) = BackgroundTaskStore.Task(
        state.name, state, listOf(BackgroundTaskStore.Step("step", "synthetic instruction")))

    @Test fun incompletePanelExcludesCompletedAndCancelledTasks() {
        val list = BackgroundTaskStore.State.values().map(::task)
        assertEquals(setOf("QUEUED", "RUNNING", "PAUSED"),
            incompleteTasks(list).map { it.id }.toSet())
        assertEquals(listOf("COMPLETED"), completedTasks(list).map { it.id })
    }

    @Test fun deletionRequiresExplicitConfirmation() {
        assertFalse(requiresDeleteConfirmation(false))
        assertTrue(requiresDeleteConfirmation(true))
    }
}
