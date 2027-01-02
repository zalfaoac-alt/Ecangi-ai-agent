package org.ecangi.agent.iaaa

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class BackgroundTaskStopReceiverTest {
    @get:Rule val folder = TemporaryFolder()
    @Test fun notificationStopPersistsCancellationAndCancelsWorkManagerScheduler() {
        val store = BackgroundTaskStore(folder.root)
        val scheduler = object : BackgroundTaskController.Scheduler {
            var cancelled = false
            override fun enqueue(taskId: String, append: Boolean) { }
            override fun cancel(taskId: String) { cancelled = true }
            override fun isActive(taskId: String) = true
        }
        val controller = BackgroundTaskController(store, scheduler)
        val task = controller.create("a synthetic background step")
        var confirmations = 0
        assertTrue(BackgroundTaskStopReceiver.stopAndConfirm(controller, task.id) {
            confirmations++
        })
        assertEquals(1, confirmations)
        assertFalse(BackgroundTaskStopReceiver.stopAndConfirm(controller, task.id) {
            confirmations++
        })
        assertEquals(1, confirmations)
        assertTrue(scheduler.cancelled)
        assertEquals(BackgroundTaskStore.State.CANCELLED, store.get(task.id)!!.state)
        assertFalse(controller.resume(task.id))
    }
}
