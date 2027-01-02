package org.ecangi.agent.iaaa

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class BackgroundTaskNotifierTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun declinedNotificationPermissionDoesNotStopTaskExecution() {
        assertFalse(BackgroundTaskNotifier.canNotify(false))
        val store = BackgroundTaskStore(folder.root)
        val scheduler = object : BackgroundTaskController.Scheduler {
            var scheduled = false
            override fun enqueue(taskId: String, append: Boolean) { scheduled = true }
            override fun cancel(taskId: String) { }
            override fun isActive(taskId: String) = false
        }
        val task = BackgroundTaskController(store, scheduler).create("Read synthetic source")
        assertTrue(scheduler.scheduled)
        assertEquals(BackgroundTaskStore.State.QUEUED, store.get(task.id)!!.state)
    }

    @Test fun stoppedConfirmationExpiresAfterFiveSecondsAndUsesDistinctId() {
        val id = "123e4567-e89b-12d3-a456-426614174000"
        assertEquals(5_000L, BackgroundTaskNotifier.STOPPED_TIMEOUT_MILLIS)
        assertNotEquals(BackgroundTaskNotifier.identifier(id),
            BackgroundTaskNotifier.stoppedIdentifier(id))
        assertEquals(BackgroundTaskNotifier.stoppedIdentifier(id),
            BackgroundTaskNotifier.stoppedIdentifier(id))
        assertNotEquals(BackgroundTaskNotifier.stoppedIdentifier(id),
            BackgroundTaskNotifier.stoppedIdentifier("123e4567-e89b-12d3-a456-426614174001"))
        assertFalse(BackgroundTaskNotifier.shouldConfirmStop(false))
        assertTrue(BackgroundTaskNotifier.shouldConfirmStop(true))
    }

    @Test fun idForTaskIsStableAcrossCalls() {
        val id = "123e4567-e89b-12d3-a456-426614174000"
        assertEquals(BackgroundTaskNotifier.identifier(id), BackgroundTaskNotifier.identifier(id))
    }
}
