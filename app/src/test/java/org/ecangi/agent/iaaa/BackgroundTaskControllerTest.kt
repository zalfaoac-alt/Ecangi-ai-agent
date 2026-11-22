package org.ecangi.agent.iaaa

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class BackgroundTaskControllerTest {
    @get:Rule val folder = TemporaryFolder()
    private class FakeScheduler : BackgroundTaskController.Scheduler {
        val scheduled = mutableListOf<Pair<String, Boolean>>()
        val cancelled = mutableListOf<String>()
        override fun enqueue(taskId: String, append: Boolean) {
            scheduled.add(taskId to append)
        }
        override fun cancel(taskId: String) { cancelled.add(taskId) }
    }

    @Test fun creationSchedulesOnceAndContinuationUsesAppend() {
        val store = BackgroundTaskStore(folder.root)
        val fake = FakeScheduler()
        val controller = BackgroundTaskController(store, fake)
        val task = controller.create(listOf("one", "two", "three"))
        assertEquals(listOf(task.id to false), fake.scheduled)
        val first = requireNotNull(store.begin(task.id, "w1"))
        assertTrue(store.complete(task.id, "w1", first.id, "verified"))
        assertTrue(controller.scheduleNext(task.id))
        assertEquals(listOf(task.id to false, task.id to true), fake.scheduled)
    }

    @Test fun stopCancelsSchedulerAndCannotResume() {
        val store = BackgroundTaskStore(folder.root)
        val fake = FakeScheduler()
        val controller = BackgroundTaskController(store, fake)
        val task = controller.create(listOf("one", "two", "three"))
        assertTrue(controller.stop(task.id))
        assertEquals(listOf(task.id), fake.cancelled)
        assertFalse(controller.resume(task.id))
        assertFalse(controller.scheduleNext(task.id))
        assertEquals(1, fake.scheduled.size)
    }

    @Test fun pausedTaskIsListedForRecoveryAndMayBeDeleted() {
        val store = BackgroundTaskStore(folder.root)
        val fake = FakeScheduler()
        val controller = BackgroundTaskController(store, fake)
        val task = controller.create(listOf("one", "two"))
        val one = requireNotNull(store.begin(task.id, "w1"))
        assertTrue(store.pause(task.id, "w1", "temporary_failure"))
        assertEquals(one.id, store.get(task.id)!!.steps[0].id)
        assertEquals(task.id, controller.pending().single().id)
        assertTrue(controller.resume(task.id))
        assertEquals(listOf(task.id to false, task.id to false), fake.scheduled)
        assertTrue(controller.delete(task.id))
        assertTrue(controller.pending().isEmpty())
    }
}
