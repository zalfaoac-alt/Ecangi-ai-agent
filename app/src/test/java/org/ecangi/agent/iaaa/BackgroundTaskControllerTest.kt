package org.ecangi.agent.iaaa

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class BackgroundTaskControllerTest {
    @get:Rule val folder = TemporaryFolder()
    private val source = "123e4567-e89b-12d3-a456-426614174000"
    private fun proof(text: String) = BackgroundTaskStore.Verified(
        listOf(BackgroundTaskStore.Citation(text, text, source)), 0)
    private class FakeScheduler : BackgroundTaskController.Scheduler {
        val scheduled = mutableListOf<Pair<String, Boolean>>()
        val cancelled = mutableListOf<String>()
        var active = false
        override fun enqueue(taskId: String, append: Boolean) { scheduled.add(taskId to append) }
        override fun cancel(taskId: String) { cancelled.add(taskId); active = false }
        override fun isActive(taskId: String) = active
    }

    @Test fun creationSchedulesOnceAndContinuationUsesAppend() {
        val store = BackgroundTaskStore(folder.root)
        val fake = FakeScheduler()
        val controller = BackgroundTaskController(store, fake)
        val task = controller.create(listOf("one", "two", "three"))
        assertEquals(listOf(task.id to false), fake.scheduled)
        val first = requireNotNull(store.begin(task.id, "w1"))
        assertTrue(store.complete(task.id, "w1", first.id, proof("verified")))
        assertTrue(controller.scheduleNext(task.id))
        assertEquals(listOf(task.id to false, task.id to true), fake.scheduled)
    }

    @Test fun aTemporaryChatWritesNoTaskAndEnqueuesNoWorker() {
        val store = BackgroundTaskStore(folder.root)
        val fake = FakeScheduler()
        val controller = BackgroundTaskController(store, fake)
        assertNull(controller.createFromChat(listOf("synthetic private draft"), allowPersistence = false))
        assertTrue(BackgroundTaskStore(folder.root).list().isEmpty())
        assertTrue(fake.scheduled.isEmpty())
        val ordinary = requireNotNull(controller.createFromChat(listOf("saved conversation"), allowPersistence = true))
        assertEquals(listOf(ordinary.id to false), fake.scheduled)
        assertEquals(listOf("saved conversation"), BackgroundTaskStore(folder.root).list().single().steps.map { it.instruction })
    }

    @Test fun notificationStopCancelsWorkAndPersistsCancelledState() {
        val store = BackgroundTaskStore(folder.root)
        val fake = FakeScheduler()
        val controller = BackgroundTaskController(store, fake)
        val task = controller.create(listOf("one", "two", "three"))
        assertTrue(controller.stop(task.id))
        assertEquals(listOf(task.id), fake.cancelled)
        assertEquals(BackgroundTaskStore.State.CANCELLED, store.get(task.id)!!.state)
        assertFalse(controller.resume(task.id))
        assertFalse(controller.scheduleNext(task.id))
    }

    @Test fun pausedTaskIsListedForRecoveryAndMayBeDeleted() {
        val store = BackgroundTaskStore(folder.root)
        val fake = FakeScheduler()
        val controller = BackgroundTaskController(store, fake)
        val task = controller.create(listOf("one", "two"))
        val first = requireNotNull(store.begin(task.id, "w1"))
        assertTrue(store.pause(task.id, "w1", "temporary_failure"))
        assertEquals(first.id, store.get(task.id)!!.steps[0].id)
        assertEquals(task.id, controller.pending().single().id)
        assertTrue(controller.resume(task.id))
        assertTrue(controller.delete(task.id))
        assertTrue(controller.pending().isEmpty())
    }

    @Test fun deadWorkerIsResumedOnTheCurrentStepOnly() {
        val store = BackgroundTaskStore(folder.root)
        val fake = FakeScheduler()
        val controller = BackgroundTaskController(store, fake)
        val task = controller.create(listOf("one", "two", "three"))
        val first = requireNotNull(store.begin(task.id, "worker-1"))
        assertTrue(store.complete(task.id, "worker-1", first.id, proof("first result")))
        val interrupted = requireNotNull(store.begin(task.id, "dead-worker"))
        fake.active = false
        assertTrue(controller.resume(task.id))
        val next = requireNotNull(store.begin(task.id, "recovered-worker"))
        assertEquals(interrupted.id, next.id)
        assertEquals("two", next.instruction)
        assertEquals(1, store.get(task.id)!!.next)
        assertEquals("first result", store.get(task.id)!!.steps[0].answer)
        assertEquals(2, fake.scheduled.count { it.first == task.id })
    }

    @Test fun activeWorkLeaseCannotBeStolen() {
        val store = BackgroundTaskStore(folder.root)
        val fake = FakeScheduler()
        val controller = BackgroundTaskController(store, fake)
        val task = controller.create(listOf("one"))
        requireNotNull(store.begin(task.id, "live-worker"))
        fake.active = true
        assertFalse(controller.resume(task.id))
        assertEquals("live-worker", store.get(task.id)!!.lease)
    }

    @Test fun reopeningRecoversDeadWorkerWithoutReplayingFinishedStep() {
        val store = BackgroundTaskStore(folder.root)
        val fake = FakeScheduler()
        val controller = BackgroundTaskController(store, fake)
        val task = controller.create(listOf("read", "summarize"))
        val step = requireNotNull(store.begin(task.id, "first"))
        assertTrue(store.complete(task.id, "first", step.id, proof("verified first")))
        requireNotNull(store.begin(task.id, "dead"))
        assertEquals(task.id, controller.recoverAbandoned().single().id)
        assertEquals(1, store.get(task.id)!!.next)
        assertEquals(BackgroundTaskStore.State.QUEUED, store.get(task.id)!!.state)
    }

    @Test fun textPlanRoutesEachNonBlankLineToASeparateStep() {
        val controller = BackgroundTaskController(BackgroundTaskStore(folder.root), FakeScheduler())
        val task = controller.create("first\n\nsecond\nthird")
        assertEquals(listOf("first", "second", "third"), task.steps.map { it.instruction })
        try { controller.create((1..13).joinToString("\n") { "step-$it" }); fail("must reject") }
        catch (e: IllegalArgumentException) { assertTrue(e.message!!.contains("12")) }
    }
}
