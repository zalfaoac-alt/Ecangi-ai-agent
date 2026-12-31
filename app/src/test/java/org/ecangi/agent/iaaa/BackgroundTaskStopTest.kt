package org.ecangi.agent.iaaa

import org.ecangi.agent.iaaa.BackgroundTaskStore.State
import org.ecangi.agent.iaaa.deepmemory.DeviceKey
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class BackgroundTaskStopTest {
    @get:Rule val folder = TemporaryFolder()
    private companion object { const val KEY_BYTES = 32 }

    private class Work(val duringCheck: () -> Unit = {}) : BackgroundTaskController.Scheduler {
        val enqueued = mutableListOf<String>()
        val cancelled = mutableListOf<String>()
        var cancelledAll = 0
        override fun enqueue(taskId: String, append: Boolean) { enqueued += taskId }
        override fun cancel(taskId: String) { cancelled += taskId }
        override fun cancelAll() { cancelledAll++ }
        override fun isActive(taskId: String): Boolean { duringCheck(); return false }
    }

    @Before @After fun running() = ScreenPolicy.resume(byOwner = true)

    @Test fun stopEndsWaitingAndRunningTasksAndNothingRevivesThem() {
        val store = BackgroundTaskStore(folder.root)
        val work = Work()
        val controller = BackgroundTaskController(store, work)
        val waiting = controller.create(listOf("one"))
        val running = controller.create(listOf("two"))
        val paused = controller.create(listOf("three"))
        requireNotNull(store.begin(running.id, "w1"))
        requireNotNull(store.begin(paused.id, "w2"))
        assertTrue(store.pause(paused.id, "w2", "fault"))
        val listener: (Boolean) -> Unit = { if (it) BackgroundTaskStop.cancelAll(store, work) }
        ScreenPolicy.addStopListener(listener)
        try {
            ScreenPolicy.stopAll(byOwner = true)
            ScreenPolicy.resume(byOwner = true)   // at once
        } finally { ScreenPolicy.removeStopListener(listener) }
        work.enqueued.clear()
        controller.recoverAbandoned()             // he opens the app again
        assertTrue("nothing restarts by itself: ${work.enqueued}", work.enqueued.isEmpty())
        assertEquals(listOf(State.CANCELLED, State.CANCELLED, State.PAUSED),
            listOf(waiting, running, paused).map { store.get(it.id)!!.state })
        assertEquals(setOf(waiting.id, running.id), work.cancelled.toSet())
        assertEquals(1, work.cancelledAll)
        assertTrue("his own tap still continues a paused task", controller.resume(paused.id))
    }

    @Test fun whileStoppedNothingIsCreatedResumedOrRecovered() {
        val store = BackgroundTaskStore(folder.root)
        val work = Work()
        val controller = BackgroundTaskController(store, work)
        val left = store.create(listOf("queued before a crash"))
        ScreenPolicy.stopAll(byOwner = true)
        assertNull(BackgroundTaskStop.admission())
        assertThrows(IllegalStateException::class.java) { controller.create(listOf("new")) }
        assertFalse(controller.resume(left.id))
        controller.recoverAbandoned()
        assertEquals(State.CANCELLED, store.get(left.id)!!.state)
        assertEquals(1, store.list().size)
        assertTrue(work.enqueued.isEmpty())
    }

    @Test fun aStopThatCannotBeSavedNowStillEndsTheTasksForGood() {
        val store = BackgroundTaskStore(folder.root)
        val work = Work()
        val waiting = BackgroundTaskController(store, work).create(listOf("one"))
        val running = BackgroundTaskController(store, work).create(listOf("two"))
        val step = requireNotNull(store.begin(running.id, "w1"))
        var keyAvailable = false
        val key = javax.crypto.spec.SecretKeySpec(ByteArray(KEY_BYTES), "AES")
        try {
            // The phone's key is unavailable at the moment of Stop: the sealed list can be neither read nor written.
            DeviceKey.override = { key }
            store.create(listOf("three")).also { store.cancel(it.id) }   // seals the list
            DeviceKey.override = { key.takeIf { keyAvailable } }
            work.enqueued.clear()
            BackgroundTaskStop.cancelAll(store, work)
            assertEquals(1, work.cancelledAll)

            keyAvailable = true                                          // later, after Stop was lifted
            val later = BackgroundTaskStore(folder.root)
            BackgroundTaskController(later, work).recoverAbandoned()
            assertTrue("nothing restarts: ${work.enqueued}", work.enqueued.isEmpty())
            assertEquals(listOf(State.CANCELLED, State.CANCELLED),
                listOf(waiting, running).map { later.get(it.id)!!.state })
            assertFalse(later.complete(running.id, "w1", step.id, BackgroundTaskStore.Verified(listOf(
                BackgroundTaskStore.Citation("t", "t", "s")), 0)))
            val fresh = BackgroundTaskController(later, work).create(listOf("asked after the Stop"))
            assertEquals("new work is not caught by the old Stop", State.QUEUED, later.get(fresh.id)!!.state)
            assertEquals(State.CANCELLED, later.get(waiting.id)!!.state)
        } finally { DeviceKey.override = null }
    }

    @Test fun aStopWhileATaskIsBeingResumedWins() {
        val store = BackgroundTaskStore(folder.root)
        val work = Work(duringCheck = { ScreenPolicy.stopAll(byOwner = true); ScreenPolicy.resume(byOwner = true) })
        val task = store.create(listOf("one"))
        assertFalse(BackgroundTaskController(store, work).resume(task.id))
        assertTrue(work.enqueued.isEmpty())
        assertEquals(State.CANCELLED, store.get(task.id)!!.state)
    }
}
