package org.ecangi.agent.iaaa.execution

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.FileWriteProof
import org.ecangi.agent.iaaa.deepmemory.DeviceKey
import org.ecangi.agent.iaaa.deepmemory.MemoryCrypto
import org.ecangi.agent.iaaa.execution.TaskMachine.Event
import org.ecangi.agent.iaaa.execution.TaskMachine.State
import org.ecangi.agent.iaaa.execution.TaskRunner.Outcome
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.file.Files

@RunWith(AndroidJUnit4::class)
class TaskDispatchAndroidTest {
    /**
     * EAG-020 crash window. A crash (battery, process kill) leaves on disk exactly what was written at that moment, so the
     * test captures the task file and the sealed dispatch record at the crash point, lets the call return, puts the
     * captured bytes back, and opens them with a fresh store as the restarted app would. Recovery must hold the step as
     * OUTCOME_UNKNOWN and never run it again on its own.
     */
    private fun crashCase(effectHappensBeforeCrash: Boolean) = runBlocking<Unit> {
        val context = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
        DeviceKey.init(context)
        val root = Files.createTempDirectory(context.cacheDir.toPath(), "task-crash-").toFile()
        try {
            val file = File(root, "tasks.json"); val fence = File(root, "tasks.json.dispatch")
            val effect = File(root, "local-fixture.txt")
            val store = ExecutionStore(file) { 1000 }
            val input = JSONObject().put("filename", effect.name).put("content", "x")
            val id = store.create("crash fixture", "", listOf(ExecutionStore.Step("s", "local only", "save_to_file", input.toString(), "saved"))).id
            assertNotNull(store.apply(id, Event.QUEUE))
            val env = TaskRunner.Env(true, false, 1000)
            var atCrash: Pair<ByteArray, ByteArray?>? = null
            var calls = 0
            val executor: StepExecutor = { _, _ ->
                calls++
                if (effectHappensBeforeCrash) effect.appendText("x")
                atCrash = file.readBytes() to fence.takeIf { it.exists() }?.readBytes()   // the disk at the crash instant
                if (!effectHappensBeforeCrash) effect.appendText("x")
                val bytes = effect.readBytes()
                true to JSONObject().put("saved", true).put("filename", effect.name).put("bytes", bytes.size).put("readBack", true)
                    .put("content_sha256", FileWriteProof.digest(bytes)).toString()
            }
            assertEquals(Outcome.WAITING_APPROVAL, TaskRunner.advance(store, id, "worker-1", env, executor))
            assertTrue(TaskRunner.approve(store, id, 1000))
            TaskRunner.advance(store, id, "worker-1", env, executor)
            val (taskBytes, fenceBytes) = requireNotNull(atCrash)
            assertNotNull("the dispatch was reserved durably before the executor ran", fenceBytes)
            assertEquals(State.RUNNING, ExecutionStore(File(root, "probe.json").also { it.writeBytes(taskBytes) }) { 1000 }.get(id)!!.state)
            file.writeBytes(taskBytes); fence.writeBytes(fenceBytes!!)   // the restarted app sees the crash-time disk

            val later = 1000 + TaskRunner.STALE_LEASE + 1
            val restarted = ExecutionStore(file) { later }
            assertEquals("restart recovery holds the cut-short step", 1, TaskRunner.recover(restarted, later))
            assertEquals(State.OUTCOME_UNKNOWN, restarted.get(id)!!.state)
            assertEquals("nothing runs on its own after that", Outcome.NOTHING,
                TaskRunner.advance(restarted, id, "worker-2", TaskRunner.Env(true, false, later), executor))
            assertEquals(State.OUTCOME_UNKNOWN, restarted.get(id)!!.state)
            assertEquals("the step was never entered again after the restart", 1, calls)
            assertEquals("x", effect.readText())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun aCrashAfterTheEffectBeforeItsReceiptIsNeverReplayed() = crashCase(effectHappensBeforeCrash = true)

    @Test fun aCrashInsideTheStepBeforeTheEffectIsHeldForTheOwnerNotGuessed() = crashCase(effectHappensBeforeCrash = false)

    @Test fun sealedDispatchFenceSurvivesReplacingOnlyTheTaskSnapshot() = runBlocking<Unit> {
        val context = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
        DeviceKey.init(context)
        val root = Files.createTempDirectory(context.cacheDir.toPath(), "task-dispatch-").toFile()
        try {
            val file = File(root, "tasks.json")
            val effect = File(root, "local-fixture.txt")
            val store = ExecutionStore(file) { 1000 }
            val input = JSONObject().put("filename", effect.name).put("content", "x")
            val step = ExecutionStore.Step("local-step", "local only", "save_to_file", input.toString(), "saved")
            val id = store.create("local fixture", "", listOf(step)).id
            assertNotNull(store.apply(id, Event.QUEUE))
            val env = TaskRunner.Env(true, false, 1000)
            val executor: StepExecutor = { _, _ ->
                effect.appendText("x")
                val bytes = effect.readBytes()
                true to JSONObject().put("saved", true).put("filename", effect.name)
                    .put("bytes", bytes.size).put("readBack", true)
                    .put("content_sha256", FileWriteProof.digest(bytes)).toString()
            }
            assertEquals(Outcome.WAITING_APPROVAL, TaskRunner.advance(store, id, "fixture", env, executor))
            assertTrue(TaskRunner.approve(store, id, 1000))
            val previous = file.readBytes()
            assertEquals(Outcome.COMPLETED, TaskRunner.advance(store, id, "fixture", env, executor))
            assertEquals("x", effect.readText())
            assertTrue(MemoryCrypto.isSealed(File(root, "tasks.json.dispatch").readBytes()))
            file.writeBytes(previous)
            val reopened = ExecutionStore(file) { 1000 }
            assertEquals(Outcome.UNKNOWN, TaskRunner.advance(reopened, id, "fixture", env, executor))
            assertEquals(State.OUTCOME_UNKNOWN, reopened.get(id)!!.state)
            assertEquals("the replaced snapshot cannot append again", "x", effect.readText())
        } finally {
            root.deleteRecursively() // only the uniquely created synthetic cache fixture
        }
    }

    @Test fun aBackgroundTaskWaitsWhileItsModuleIsOff() = runBlocking<Unit> {
        val context = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
        org.ecangi.agent.iaaa.screen.ScreenPolicy.resume(byOwner = true)
        val registry = org.ecangi.agent.iaaa.modules.ModuleRegistry.forApp(context)
        val was = registry.isEnabled(ExecutionModule.ID)
        val store = ExecutionTasks.store(context)
        val id = store.create("synthetic switch check", "", listOf(ExecutionStore.Step("s", "unknown tool",
            "no_such_tool", "{}", "none"))).id
        fun worker() = androidx.work.testing.TestListenableWorkerBuilder<ExecutionWorker>(context).build()
        try {
            assertTrue(registry.setEnabled(ExecutionModule.ID, true))
            assertTrue(registry.setEnabled(ExecutionModule.ID, false))
            assertNotNull(store.apply(id, Event.QUEUE))
            val waiting = store.get(id)
            assertEquals(androidx.work.ListenableWorker.Result.success(), worker().doWork())
            assertEquals("untouched", waiting, store.get(id))
            assertTrue(registry.setEnabled(ExecutionModule.ID, true))
            worker().doWork()
            assertNotEquals("on again: it is looked at", State.QUEUED, store.get(id)!!.state)
        } finally {
            androidx.work.WorkManager.getInstance(context).cancelAllWorkByTag(ExecutionModule.TAG).result.get()
            store.apply(id, Event.CANCEL, "test over")
            registry.setEnabled(ExecutionModule.ID, was)
        }
    }
}
