package org.ecangi.agent.e2e

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.WorkManager
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import org.ecangi.agent.cleanv2.ChatDeletion
import org.ecangi.agent.cleanv2.ChatHistoryManager
import org.ecangi.agent.cleanv2.ChatSession
import org.ecangi.agent.cleanv2.components.ChatMessage
import org.ecangi.agent.iaaa.BackgroundTaskController
import org.ecangi.agent.iaaa.BackgroundTaskStore
import org.ecangi.agent.iaaa.BackgroundTaskWorker
import org.ecangi.agent.iaaa.createResearch
import org.ecangi.agent.iaaa.research.ResearchTaskSpec
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Where background work meets the rest of Eagle, with Android's real WorkManager: his Stop, and his deletions. */
@RunWith(AndroidJUnit4::class)
class BackgroundSeamsDeviceTest : InstrumentationBase() {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
    private val store get() = BackgroundTaskStore(app.filesDir)
    private val controller get() = BackgroundTaskController(app)

    @After fun liftStop() { ScreenPolicy.resume(byOwner = true) }

    private fun until(what: String, seconds: Int = 90, met: () -> Boolean) {
        val end = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds.toLong())
        while (!met()) {
            assertTrue("$what; tasks=${store.list().map { it.state to it.errorCode }}", System.nanoTime() < end)
            Thread.sleep(100)
        }
    }

    @Test fun hisFinalStopEndsAManualTaskInFlightAndANewOneFinishesAfterwards() {
        useFake(FakeModelProvider.Mode.WAIT_FOR_STOP)
        val id = controller.create(listOf("SEAM A", "SEAM B")).id
        until("the task never started") { store.get(id)?.state == BackgroundTaskStore.State.RUNNING }
        ScreenPolicy.stopAll(byOwner = true)
        until("Stop did not reach the task", 20) { store.get(id)?.state == BackgroundTaskStore.State.CANCELLED }
        ScreenPolicy.resume(byOwner = true)
        assertFalse("a finally stopped task is never resumed", controller.resume(id))
        useFake(FakeModelProvider.Mode.FACT)
        val next = controller.create(listOf("SEAM C")).id
        until("the new task did not finish") { store.get(next)?.state == BackgroundTaskStore.State.COMPLETED }
    }

    @Test fun aChatDeletedForGoodTakesItsRunningResearchWithIt() = runBlocking {
        useFake(FakeModelProvider.Mode.WAIT_FOR_STOP)
        val id = controller.createResearch(
            ResearchTaskSpec(UUID.randomUUID().toString(), "SEAM research", null, "a".repeat(64))).taskId
        val kept = controller.create(listOf("SEAM kept")).id
        val journals = File(app.noBackupFilesDir, "background-research")
        assertTrue(journals.list().orEmpty().any { it.startsWith(id) })
        val chat = ChatSession("seam-chat", "seam", listOf(ChatMessage("user", "q", 1L),
            ChatMessage("assistant", "started", 2L, research = id)), 2L)
        assertTrue(ChatHistoryManager.saveSessions(app, listOf(chat)))
        val binned = requireNotNull(ChatHistoryManager.setTrashed(app, chat, true))
        assertEquals("the trash alone deletes nothing", id, store.get(id)?.id)
        assertEquals(1, ChatDeletion.forGood(app, listOf(binned))?.size)
        assertNull(store.get(id))
        assertEquals(emptyList<String>(), journals.list().orEmpty().filter { it.startsWith(id) })
        until("its work still runs", 20) {
            WorkManager.getInstance(app).getWorkInfosForUniqueWork("ignacio-bg:$id").get().all { it.state.isFinished }
        }
        assertEquals("another task is not touched", kept, store.get(kept)?.id)
        controller.delete(kept)
        Unit
    }
}
