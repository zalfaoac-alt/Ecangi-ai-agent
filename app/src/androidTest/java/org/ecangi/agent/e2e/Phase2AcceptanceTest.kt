package org.ecangi.agent.e2e

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.ecangi.agent.cleanv2.StopController
import org.ecangi.agent.cleanv2.stopChat
import org.ecangi.agent.iaaa.BackgroundTaskNotifier
import org.ecangi.agent.iaaa.BackgroundTaskStore
import org.ecangi.agent.iaaa.BackgroundTaskWorker
import org.ecangi.agent.iaaa.deepmemory.DeviceKey
import org.ecangi.agent.iaaa.execution.ExecutionStore
import org.ecangi.agent.iaaa.execution.ExecutionTasks
import org.ecangi.agent.iaaa.execution.TaskMachine
import org.ecangi.agent.iaaa.execution.TaskRunner
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.ecangi.agent.voice.live.LiveTaskBroker
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

/** Uses Android storage and NotificationManager with synthetic content and no live provider calls. */
@RunWith(AndroidJUnit4::class)
class Phase2AcceptanceTest {
    private val instrument get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrument.targetContext
    private lateinit var root: File

    @Before fun prepare() {
        root = File(context.cacheDir, "phase2-" + UUID.randomUUID()).apply { check(mkdirs()) }
        DeviceKey.init(context)
        ScreenPolicy.attach(context)
        ScreenPolicy.resume(byOwner = true)
    }

    @After fun clean() {
        ScreenPolicy.resume(byOwner = true)
        if (::root.isInitialized) root.deleteRecursively()
    }

    private fun env() = TaskRunner.Env(true, false, System.currentTimeMillis())
    private fun queue(store: ExecutionStore, tool: String): String {
        val step = ExecutionStore.Step(UUID.randomUUID().toString(), "fixture", tool, "{}", "fixture proof")
        val t = store.create("acceptance fixture", "owner fixture", listOf(step))
        assertNotNull(store.apply(t.id, TaskMachine.Event.QUEUE))
        return t.id
    }

    @Test fun chatAndVoiceStopDoNotCancelUnrelatedPersistentTask() = runBlocking {
        withTimeout(12_000) {
            val store = ExecutionStore(File(root, "execution.json"))
            val id = queue(store, "save_to_file")
            val persistentEntered = CompletableDeferred<Unit>()
            val voiceEntered = CompletableDeferred<Unit>()
            val voiceEnded = CompletableDeferred<Unit>()
            val persistent = async {
                TaskRunner.advanceUntilStop(store, id, "persistent", env()) { _, _ ->
                    persistentEntered.complete(Unit)
                    awaitCancellation()
                }
            }
            val broker = LiveTaskBroker(this, quickWaitMs = 100)
            try {
                persistentEntered.await()
                broker.dispatch("synthetic private voice request", executeCore = {
                    voiceEntered.complete(Unit)
                    try { awaitCancellation() } finally { voiceEnded.complete(Unit) }
                })
                voiceEntered.await()
                val local = StopController()
                var stoppedReplies = 0
                local.register("reply") { stoppedReplies++ }
                instrument.runOnMainSync { stopChat(local, true) {} }
                assertEquals(1, stoppedReplies)
                assertFalse(voiceEnded.isCompleted)
                assertFalse(ScreenPolicy.stopped.get())

                broker.close()
                voiceEnded.await()
                assertFalse(ScreenPolicy.stopped.get())
                assertEquals(TaskMachine.State.RUNNING, store.get(id)?.state)
                assertTrue(persistent.isActive)
            } finally {
                broker.close()
                TaskRunner.cancel(store, id)
                persistent.cancel()
            }
        }
    }

    @Test fun globalStopPausesAndroidBackedResearchWithoutPublishingLateResult() = runBlocking {
        withTimeout(12_000) {
            val store = BackgroundTaskStore(root)
            val task = store.create(listOf("read fixture", "next fixture"))
            val entered = CompletableDeferred<Unit>()
            val work = async {
                BackgroundTaskWorker.advanceOneUntilStop(store, task.id, "research", task.steps.first().id) {
                    entered.complete(Unit)
                    try { awaitCancellation() } finally { /* Any cancelled work must not publish. */ }
                }
            }
            entered.await()
            try {
                instrument.runOnMainSync { ScreenPolicy.stopAll(byOwner = true) }
                assertEquals(BackgroundTaskWorker.Companion.Outcome.OWNER_STOPPED, work.await())
                val persisted = BackgroundTaskStore(root).get(task.id)!!
                assertEquals(BackgroundTaskStore.State.PAUSED, persisted.state)
                assertEquals(0, persisted.next)
                assertNull(persisted.steps.first().answer)
                assertTrue(ScreenPolicy.stopped.get())
            } finally { work.cancel() }
        }
    }

    @Test fun cancellingOneTaskLeavesAnotherRunningAndGlobalStopNeverReplaysItsWrite() = runBlocking {
        withTimeout(12_000) {
            val store = ExecutionStore(File(root, "execution.json"))
            val firstId = queue(store, "save_to_file")
            val secondId = queue(store, "save_to_file")
            val oneStarted = CompletableDeferred<Unit>()
            val twoStarted = CompletableDeferred<Unit>()
            val one = async {
                TaskRunner.advanceUntilStop(store, firstId, "first", env()) { _, _ ->
                    oneStarted.complete(Unit); awaitCancellation()
                }
            }
            val two = async {
                TaskRunner.advanceUntilStop(store, secondId, "second", env()) { _, _ ->
                    twoStarted.complete(Unit); awaitCancellation()
                }
            }
            try {
                oneStarted.await(); twoStarted.await()
                assertNull(store.apply(secondId, TaskMachine.Event.PAUSE))
                assertTrue(TaskRunner.cancel(store, firstId))
                assertEquals(TaskRunner.Outcome.NOTHING, one.await())
                assertEquals(TaskMachine.State.CANCELLED, store.get(firstId)?.state)
                assertEquals(TaskMachine.State.RUNNING, store.get(secondId)?.state)
                assertFalse(ScreenPolicy.stopped.get())

                instrument.runOnMainSync { ScreenPolicy.stopAll(byOwner = true) }
                assertEquals(TaskRunner.Outcome.UNKNOWN, two.await())
                val reopened = ExecutionStore(File(root, "execution.json"))
                assertEquals(TaskMachine.State.OUTCOME_UNKNOWN, reopened.get(secondId)?.state)
                assertNull(reopened.apply(secondId, TaskMachine.Event.RESUME))
                ScreenPolicy.resume(byOwner = true)
                assertEquals(TaskRunner.Outcome.NOTHING, TaskRunner.advanceUntilStop(reopened, secondId, "retry", env()) { _, _ ->
                    error("Uncertain write must never be replayed automatically")
                })
            } finally { one.cancel(); two.cancel() }
        }
    }

    private fun posted(manager: NotificationManager, id: Int, predicate: (Notification) -> Boolean = { true }): Notification {
        val end = SystemClock.elapsedRealtime() + 5_000
        while (SystemClock.elapsedRealtime() < end) {
            manager.activeNotifications.firstOrNull { it.id == id }?.notification?.let { if (predicate(it)) return it }
            SystemClock.sleep(40)
        }
        throw AssertionError("Android did not post notification id=$id")
    }

    @Test fun realAndroidNotificationsReplaceProgressAndHideSensitiveLockScreenText() {
        instrument.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.POST_NOTIFICATIONS)
        val manager = requireNotNull(context.getSystemService(NotificationManager::class.java))
        val background = BackgroundTaskNotifier(context)
        val researchId = UUID.randomUUID().toString()
        val privateText = "PHASE2_PRIVATE_" + UUID.randomUUID()
        val resultId = BackgroundTaskNotifier.resultIdentifier(researchId)
        val taskIds = mutableListOf<Int>()
        try {
            assertTrue(background.show(researchId, 1, 2))
            posted(manager, BackgroundTaskNotifier.identifier(researchId))
            for (kind in BackgroundTaskNotifier.Companion.ResultKind.values()) {
                val expected = BackgroundTaskNotifier.resultText(kind)
                assertTrue(background.showOutcome(researchId, kind))
                val item = posted(manager, resultId) { it.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString() == expected }
                assertEquals(Notification.VISIBILITY_PRIVATE, item.visibility)
                assertFalse(manager.activeNotifications.any { it.id == BackgroundTaskNotifier.identifier(researchId) })
            }
            for (state in listOf(TaskMachine.State.COMPLETED, TaskMachine.State.FAILED, TaskMachine.State.WAITING_FOR_APPROVAL,
                TaskMachine.State.WAITING_FOR_RESOURCE, TaskMachine.State.CANCELLED, TaskMachine.State.OUTCOME_UNKNOWN)) {
                val id = UUID.randomUUID().toString()
                val notificationId = ("exec:" + id).hashCode() and Int.MAX_VALUE
                taskIds += notificationId
                val t = ExecutionStore.Task(id, privateText, "fixture", state,
                    listOf(ExecutionStore.Step("step", privateText, "save_to_file", "{}", "proof")))
                ExecutionTasks.notify(context, t)
                val item = posted(manager, notificationId)
                assertEquals(Notification.VISIBILITY_PRIVATE, item.visibility)
                assertEquals(ExecutionTasks.message(t), item.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString())
                val public = requireNotNull(item.publicVersion)
                assertFalse(public.extras.getCharSequence(Notification.EXTRA_TEXT).toString().contains(privateText))
                assertEquals("تحديث بشأن مهمة. افتح إيجل.", public.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString())
            }
        } finally {
            background.clear(researchId)
            manager.cancel(resultId)
            taskIds.forEach(manager::cancel)
        }
    }
}
