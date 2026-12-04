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
import org.ecangi.agent.iaaa.deepmemory.DeviceKey
import org.ecangi.agent.iaaa.execution.ExecutionStore
import org.ecangi.agent.iaaa.execution.ExecutionTasks
import org.ecangi.agent.iaaa.execution.ResearchTasks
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

    @Test fun globalStopPausesResearchWithoutSavingALateResult() = runBlocking {
        withTimeout(12_000) {
            val store = ExecutionStore(File(root, "execution.json"))
            val task = ResearchTasks.create(store, "read fixture\nnext fixture")
            val entered = CompletableDeferred<Unit>()
            val work = async {
                TaskRunner.advanceUntilStop(store, task.id, "research", env()) { _, _ ->
                    entered.complete(Unit)
                    try { awaitCancellation() } finally { /* A cancelled read must not publish anything. */ }
                }
            }
            entered.await()
            try {
                instrument.runOnMainSync { ScreenPolicy.stopAll(byOwner = true) }
                runCatching { work.await() }
                val persisted = ExecutionStore(File(root, "execution.json")).get(task.id)!!
                assertNotEquals(TaskMachine.State.COMPLETED, persisted.state)
                assertEquals(0, persisted.next)
                assertEquals("", persisted.steps.first().citations)
                assertNotEquals(ExecutionStore.StepState.DONE, persisted.steps.first().state)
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
                assertEquals(TaskRunner.Outcome.UNKNOWN, one.await())
                val cancelled = requireNotNull(ExecutionStore(File(root, "execution.json")).get(firstId))
                assertEquals(TaskMachine.State.OUTCOME_UNKNOWN, cancelled.state)
                assertTrue(cancelled.cancelAfterReconciliation)
                assertTrue(TaskRunner.resolveUnknown(store, firstId, false, requireNotNull(cancelled.current)))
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

    @Test fun cancellationPreservesAnAppliedWriteWithoutReplayingOrContinuing() = runBlocking {
        val store = ExecutionStore(File(root, "durable.json"))
        val touched = File(root, "synthetic-side-effect")
        val task = store.create("synthetic write then read", "offline test", listOf(
            ExecutionStore.Step("first", "write", "save_to_file", "{}", "fixture file"),
            ExecutionStore.Step("second", "read", "arithmetic", "{}", "fixture arithmetic")))
        val id = task.id
        assertNotNull(store.apply(id, TaskMachine.Event.QUEUE))
        val start = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        val operation = async {
            TaskRunner.advance(store, id, "synthetic-writer", env()) { _, _ ->
                kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                    touched.writeText("committed fixture")
                    start.complete(Unit)
                    finish.await()
                }
                true to """{"saved":true,"filename":"fixture.txt","bytes":17,"readBack":true}"""
            }
        }
        try {
            withTimeout(8_000) { start.await() }
            assertTrue(TaskRunner.cancel(store, id))
            val reopened = ExecutionStore(File(root, "durable.json"))
            val state = requireNotNull(reopened.get(id))
            val shown = requireNotNull(state.current)
            assertEquals(TaskMachine.State.OUTCOME_UNKNOWN, state.state)
            assertTrue(state.cancelAfterReconciliation)
            assertFalse("Do not reconcile while the write is unwinding", TaskRunner.resolveUnknown(reopened, id, true, shown))
            finish.complete(Unit)
            assertEquals(TaskRunner.Outcome.UNKNOWN, withTimeout(8_000) { operation.await() })
            assertFalse("A stale displayed attempt cannot resolve a different attempt",
                TaskRunner.resolveUnknown(reopened, id, true, shown.copy(attempts = shown.attempts - 1)))
            assertFalse("A stale displayed payload cannot resolve different arguments",
                TaskRunner.resolveUnknown(reopened, id, true, shown.copy(args = """{"changed":true}""")))
            assertTrue(TaskRunner.resolveUnknown(reopened, id, true, shown))
            assertEquals(TaskMachine.State.CANCELLED, reopened.get(id)?.state)
            assertEquals(ExecutionStore.StepState.PENDING, reopened.get(id)?.steps?.get(1)?.state)
            assertEquals(0, reopened.get(id)?.steps?.get(1)?.attempts)
            assertEquals("committed fixture", touched.readText())
            assertEquals(TaskRunner.Outcome.NOTHING, TaskRunner.advance(reopened, id, "another", env()) { _, _ ->
                error("A cancelled consequential step must not replay")
            })
        } finally {
            finish.complete(Unit)
            operation.cancel()
        }
    }

    @Test fun voiceReviewNotificationIsVisibleButCannotAuthorize() {
        val manager = context.getSystemService(NotificationManager::class.java)
        val ui = instrument.uiAutomation
        ui.grantRuntimePermission(context.packageName, Manifest.permission.POST_NOTIFICATIONS)
        val notice = org.ecangi.agent.voice.live.LiveApprovalNotice
        try {
            notice.post(context, manager)
            val approval = posted(manager, notice.ID)
            assertEquals(NotificationManager.IMPORTANCE_HIGH, manager.getNotificationChannel(approval.channelId).importance)
            assertEquals(notice.TITLE, approval.extras.getCharSequence(Notification.EXTRA_TITLE))
            assertNotNull(approval.contentIntent)
            assertTrue(approval.actions.isNullOrEmpty())
            assertNull(approval.fullScreenIntent)
            assertEquals(Notification.VISIBILITY_PRIVATE, approval.visibility)
            val review = notice.reviewIntent(context)
            assertEquals("org.ecangi.agent.voice.live.MainActivity", review.component?.className)
            assertFalse(review.getBooleanExtra("eagle_live_start", false))
            notice.postTaskUpdate(context, manager)
            val task = posted(manager, notice.TASK_ID)
            assertNotEquals(approval.channelId, task.channelId)
            assertTrue(task.actions.isNullOrEmpty())
            assertEquals(Notification.VISIBILITY_PRIVATE, task.visibility)
        } finally {
            manager.cancel(notice.ID)
            manager.cancel(notice.TASK_ID)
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
        val privateText = "PHASE2_PRIVATE_" + UUID.randomUUID()
        val taskIds = mutableListOf<Int>()
        try {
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
            taskIds.forEach(manager::cancel)
        }
    }

    /** Audit F21: the final notice replaces the progress notice of the same task (one notice, not two). */
    @Test fun aFinalNoticeReplacesTheProgressNoticeOfTheSameTask() {
        instrument.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.POST_NOTIFICATIONS)
        val manager = requireNotNull(context.getSystemService(NotificationManager::class.java))
        val id = UUID.randomUUID().toString()
        val notificationId = ("exec:" + id).hashCode() and Int.MAX_VALUE
        val step = ExecutionStore.Step("step", "read", "web_search", "{}", "results found")
        val waiting = ExecutionStore.Task(id, "goal", "", TaskMachine.State.WAITING_FOR_APPROVAL, listOf(step))
        fun awaitText(expected: String) {
            val deadline = android.os.SystemClock.elapsedRealtime() + 7_000
            var last: String? = null
            do {
                val active = manager.activeNotifications.filter { it.id == notificationId }
                org.junit.Assert.assertTrue("the same task must not acquire multiple notifications", active.size <= 1)
                last = active.singleOrNull()?.notification?.extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString()
                if (last == expected) return
                android.os.SystemClock.sleep(50)
            } while (android.os.SystemClock.elapsedRealtime() < deadline)
            assertEquals("Android did not publish the required notification text", expected, last)
        }
        try {
            ExecutionTasks.notify(context, waiting)
            awaitText("مهمة «goal» تنتظر موافقتك أو وجودك على الهاتف: read")
            val complete = waiting.copy(state = TaskMachine.State.COMPLETED, next = 1,
                steps = listOf(step.copy(state = ExecutionStore.StepState.DONE, verified = true, output = """{"results":[{"url":"https://example.org/proof"}]}""")))
            ExecutionTasks.notify(context, complete)
            awaitText("انتهت مهمة «goal» وتم التحقق من كل خطواتها.")
        } finally {
            manager.cancel(notificationId)
        }
    }
}
