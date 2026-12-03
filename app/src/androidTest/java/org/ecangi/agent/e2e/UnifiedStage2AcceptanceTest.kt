package org.ecangi.agent.e2e

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.ecangi.agent.iaaa.execution.ExecutionStore
import org.ecangi.agent.iaaa.execution.ExecutionTasks
import org.ecangi.agent.iaaa.execution.ExecutionWorker
import org.ecangi.agent.iaaa.execution.ResearchTasks
import org.ecangi.agent.iaaa.execution.TaskMachine
import org.ecangi.agent.iaaa.execution.TaskRunner
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class UnifiedStage2AcceptanceTest {
    private val instrument get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrument.targetContext
    private fun env() = TaskRunner.Env(true, false, System.currentTimeMillis())

    @Test fun workManagerPersistsStopBetweenResearchCheckpointsAndPostsPrivateNotice() = runBlocking {
        instrument.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.POST_NOTIFICATIONS)
        ScreenPolicy.attach(context)
        ScreenPolicy.resume(byOwner = true)
        val store = ExecutionTasks.store(context)
        val manager = requireNotNull(context.getSystemService(NotificationManager::class.java))
        val privateText = "STAGE2_PRIVATE_" + UUID.randomUUID()
        val task = ResearchTasks.create(store, privateText + "\nnext synthetic checkpoint")
        val noticeId = ("exec:" + task.id).hashCode() and Int.MAX_VALUE
        val work = WorkManager.getInstance(context)
        val request = OneTimeWorkRequestBuilder<ExecutionWorker>().build()
        try {
            val proof = """{"citations":[{"text":"a checked quote","quote":"a checked quote","sourceId":"fixture"}]}"""
            assertEquals(TaskRunner.Outcome.STEP_DONE,
                TaskRunner.advance(store, task.id, "fixture", env()) { _, _ -> true to proof })
            instrument.runOnMainSync { ScreenPolicy.stopAll(byOwner = true) }
            withContext(kotlinx.coroutines.Dispatchers.IO) {
                work.enqueue(request).result.get(10, TimeUnit.SECONDS)
                val deadline = SystemClock.elapsedRealtime() + 25_000
                var state: WorkInfo.State? = null
                while (SystemClock.elapsedRealtime() < deadline) {
                    state = work.getWorkInfoById(request.id).get(3, TimeUnit.SECONDS)?.state
                    if (state?.isFinished == true) break
                    SystemClock.sleep(100)
                }
                assertEquals(WorkInfo.State.SUCCEEDED, state)
                val saved = ExecutionTasks.store(context).get(task.id)!!
                assertEquals(TaskMachine.State.PAUSED, saved.state)
                assertEquals(1, saved.next)
                assertEquals(proof, saved.steps[0].citations)
                assertEquals(0, saved.steps[1].attempts)

                val noticeDeadline = SystemClock.elapsedRealtime() + 5_000
                var notice: Notification? = null
                while (SystemClock.elapsedRealtime() < noticeDeadline) {
                    notice = manager.activeNotifications.firstOrNull { it.id == noticeId }?.notification
                    if (notice != null) break
                    SystemClock.sleep(40)
                }
                val posted = requireNotNull(notice)
                assertEquals(Notification.VISIBILITY_PRIVATE, posted.visibility)
                assertTrue(posted.extras.getCharSequence(Notification.EXTRA_TEXT).toString().contains(privateText))
                assertFalse(requireNotNull(posted.publicVersion).extras.getCharSequence(Notification.EXTRA_TEXT)
                    .toString().contains(privateText))
            }
        } finally {
            work.cancelWorkById(request.id)
            ResearchTasks.delete(store, task.id)
            manager.cancel(noticeId)
            ScreenPolicy.resume(byOwner = true)
        }
    }

    @Test fun cancellationPreservesAnAppliedWriteWithoutReplayingOrContinuing() = runBlocking {
        val root = File(context.cacheDir, "unified-stop-" + UUID.randomUUID()).apply { check(mkdirs()) }
        val store = ExecutionStore(File(root, "tasks.json"))
        val output = File(root, "actual-effect")
        val steps = listOf("save_to_file", "web_search").map { tool ->
            ExecutionStore.Step(UUID.randomUUID().toString(), tool, tool, "{}", "fixture proof")
        }
        val task = store.create("private fixture", "save a fixture", steps)
        assertNotNull(store.apply(task.id, TaskMachine.Event.QUEUE))
        val written = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val runner = async {
            TaskRunner.advance(store, task.id, "writer", env()) { _, _ ->
                withContext(NonCancellable) {
                    output.writeText("actual synthetic effect")
                    written.complete(Unit)
                    release.await()
                }
                true to """{"saved":true,"readBack":true,"bytes":23}"""
            }
        }
        try {
            withTimeout(5_000) { written.await() }
            assertTrue(TaskRunner.cancel(store, task.id))
            val reopened = ExecutionStore(File(root, "tasks.json"))
            assertEquals(TaskMachine.State.OUTCOME_UNKNOWN, reopened.get(task.id)!!.state)
            assertTrue(reopened.get(task.id)!!.cancelAfterReconciliation)
            assertFalse(TaskRunner.resolveUnknown(reopened, task.id, happened = true))
            release.complete(Unit)
            assertEquals(TaskRunner.Outcome.UNKNOWN, withTimeout(5_000) { runner.await() })
            assertTrue(TaskRunner.resolveUnknown(reopened, task.id, happened = true))
            val finished = reopened.get(task.id)!!
            assertEquals(TaskMachine.State.CANCELLED, finished.state)
            assertEquals(ExecutionStore.StepState.PENDING, finished.steps[1].state)
            assertEquals("actual synthetic effect", output.readText())
        } finally { release.complete(Unit); runner.cancel(); runner.join(); root.deleteRecursively() }
    }
    @Test fun workerPostsFinalFailureApprovalAndInterruptedWriteNotices() = runBlocking {
        instrument.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.POST_NOTIFICATIONS)
        ScreenPolicy.attach(context)
        ScreenPolicy.resume(byOwner = true)
        val manager = requireNotNull(context.getSystemService(NotificationManager::class.java))
        val store = ExecutionTasks.store(context)
        val work = WorkManager.getInstance(context)
        val request = OneTimeWorkRequestBuilder<ExecutionWorker>().build()
        val created = mutableListOf<ExecutionStore.Task>()
        fun task(label: String, tool: String, args: String): ExecutionStore.Task {
            val token = label + "_" + UUID.randomUUID()
            val task = store.create(token, "synthetic offline evidence", listOf(
                ExecutionStore.Step(UUID.randomUUID().toString(), token, tool, args, "fixture")))
            created.add(task)
            return requireNotNull(store.apply(task.id, TaskMachine.Event.QUEUE))
        }
        val completed = task("PrivateSuccess", "arithmetic", """{"operation":"add","a":15,"b":27}""")
        val failed = task("PrivateFailure", "arithmetic", """{"operation":"divide","a":15,"b":0}""")
        val approval = task("PrivateApproval", "save_to_file", "{}")
        val interrupted = task("PrivateInterrupted", "save_to_file", "{}")
        assertNotNull(store.apply(interrupted.id, TaskMachine.Event.START) {
            it.copy(lease = "dead-worker", leaseAt = System.currentTimeMillis() - TaskRunner.STALE_LEASE - 1000)
        })
        try {
            // Seed the same notification ID with an old progress/wait message; completion must replace it.
            ExecutionTasks.notifyText(context, "exec:" + completed.id, "OLD_PROGRESS_SENTINEL")
            withContext(kotlinx.coroutines.Dispatchers.IO) {
                work.enqueue(request).result.get(10, TimeUnit.SECONDS)
                val deadline = SystemClock.elapsedRealtime() + 30_000
                var state: WorkInfo.State? = null
                while (SystemClock.elapsedRealtime() < deadline) {
                    state = work.getWorkInfoById(request.id).get(3, TimeUnit.SECONDS)?.state
                    if (state?.isFinished == true) break
                    SystemClock.sleep(100)
                }
                assertEquals(WorkInfo.State.SUCCEEDED, state)
                mapOf(
                    completed to (TaskMachine.State.COMPLETED to "تم التحقق"),
                    failed to (TaskMachine.State.FAILED to "توقفت"),
                    approval to (TaskMachine.State.WAITING_FOR_APPROVAL to "تنتظر موافقتك"),
                    interrupted to (TaskMachine.State.OUTCOME_UNKNOWN to "لن أعيدها")
                ).forEach { (item, expected) ->
                    assertEquals(expected.first, store.get(item.id)!!.state)
                    val id = ("exec:" + item.id).hashCode() and Int.MAX_VALUE
                    val notice = requireNotNull(manager.activeNotifications.firstOrNull { it.id == id }).notification
                    val privateText = notice.extras.getCharSequence(Notification.EXTRA_TEXT).toString()
                    assertTrue(privateText, privateText.contains(expected.second))
                    assertFalse(privateText.contains("OLD_PROGRESS_SENTINEL"))
                    assertEquals(Notification.VISIBILITY_PRIVATE, notice.visibility)
                    val redacted = requireNotNull(notice.publicVersion)
                    assertFalse(redacted.extras.getCharSequence(Notification.EXTRA_TEXT).toString().contains(item.goal))
                    assertTrue(redacted.actions.isNullOrEmpty())
                }
                assertEquals(0, store.get(interrupted.id)!!.steps.single().attempts)
            }
        } finally {
            work.cancelWorkById(request.id).result.get(10, TimeUnit.SECONDS)
            created.forEach {
                if (store.get(it.id)?.state == TaskMachine.State.OUTCOME_UNKNOWN) {
                    TaskRunner.cancel(store, it.id)
                    TaskRunner.resolveUnknown(store, it.id, happened = false)
                } else if (store.get(it.id)?.state?.terminal == false) TaskRunner.cancel(store, it.id)
                store.delete(it.id)
                ExecutionTasks.clearNotice(context, it.id)
            }
        }
    }
}
