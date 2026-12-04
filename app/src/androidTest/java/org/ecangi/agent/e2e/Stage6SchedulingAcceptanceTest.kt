package org.ecangi.agent.e2e

import android.app.NotificationManager
import android.content.Context
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import org.ecangi.agent.iaaa.execution.ExecutionStore
import org.ecangi.agent.iaaa.execution.ExecutionTasks
import org.ecangi.agent.iaaa.execution.ExecutionWorker
import org.ecangi.agent.iaaa.execution.TaskMachine.Event
import org.ecangi.agent.iaaa.execution.TaskMachine.State
import org.ecangi.agent.iaaa.execution.TaskOrder
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class Stage6SchedulingAcceptanceTest {
    private class Fixture(val context: Context) {
        val wm = WorkManager.getInstance(context)
        val store = ExecutionTasks.store(context)
        val notices = context.getSystemService(NotificationManager::class.java)
        val previousWakes = wakes().map { it.id }.toSet()
        val previousDrains = drains().map { it.id }.toSet()
        val ids = mutableListOf<String>()
        val legacy = mutableListOf<UUID>()
        fun drains() = wm.getWorkInfosForUniqueWork(ExecutionTasks.WORK_NOW).get(3, TimeUnit.SECONDS)
        fun wakes() = wm.getWorkInfosByTag(ExecutionTasks.WAKE_TAG).get(3, TimeUnit.SECONDS)
        fun queue(label: String, priority: Int = TaskOrder.LOW, deps: List<String> = emptyList()): String {
            val task = store.create("STAGE6_$label", "offline synthetic scheduling acceptance", listOf(
                ExecutionStore.Step(UUID.randomUUID().toString(), label, "arithmetic",
                    """{"operation":"add","a":15,"b":27}""", "must compute 42")
            ), priority = priority, dependsOn = deps)
            ids += task.id
            assertNotNull(store.apply(task.id, Event.QUEUE))
            return task.id
        }
        fun defer(id: String, at: Long) {
            assertNotNull(store.apply(id, Event.START) { it.copy(lease = "fixture") })
            assertNotNull(store.apply(id, Event.TRANSIENT_ERROR) { it.copy(lease = null, retryAt = at) })
        }
        fun cleanup() {
            val mine = legacy + wakes().filterNot { it.id in previousWakes }.map { it.id } +
                drains().filterNot { it.id in previousDrains }.map { it.id }
            mine.distinct().forEach { wm.cancelWorkById(it).result.get(10, TimeUnit.SECONDS) }
            ids.reversed().forEach { id ->
                if (store.get(id)?.state?.terminal == false) store.apply(id, Event.CANCEL)
                store.delete(id)
                notices?.cancel(("exec:" + id).hashCode() and Int.MAX_VALUE)
            }
        }
    }

    private fun isolated(run: (Fixture) -> Unit) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        ScreenPolicy.attach(context)
        val wasStopped = ScreenPolicy.stopped.get()
        ScreenPolicy.resume(byOwner = true)
        val f = Fixture(context)
        try { run(f) } finally {
            f.cleanup()
            if (wasStopped) ScreenPolicy.stopAll(byOwner = true)
        }
    }

    @Test fun independentUrgentWorkBypassesDelayedAndLegacyWorkWithoutReplayingOrBreakingDependencies() = isolated { f ->
        val old = OneTimeWorkRequestBuilder<ExecutionWorker>().setInitialDelay(15, TimeUnit.MINUTES).build()
        f.legacy += old.id
        f.wm.enqueueUniqueWork(ExecutionTasks.WORK, ExistingWorkPolicy.APPEND_OR_REPLACE, old)
            .result.get(10, TimeUnit.SECONDS)
        val retry = f.queue("DEFERRED")
        f.defer(retry, System.currentTimeMillis() + 15 * 60_000L)
        ExecutionTasks.schedule(f.context)
        waitFor { f.wakes().any { it.id !in f.previousWakes && it.state == WorkInfo.State.ENQUEUED } }
        val dependent = f.queue("DEPENDENT", TaskOrder.HIGH, listOf(retry))
        val urgent = f.queue("URGENT", TaskOrder.HIGH)
        repeat(3) { ExecutionTasks.schedule(f.context) }
        waitFor { f.store.get(urgent)?.state == State.COMPLETED }
        waitFor { f.drains().filterNot { it.id in f.previousDrains }.let { jobs ->
            jobs.isNotEmpty() && jobs.all { it.state == WorkInfo.State.SUCCEEDED }
        } }
        val finished = requireNotNull(f.store.get(urgent))
        assertEquals(1, finished.steps.single().attempts)
        assertEquals(1, finished.audit.count { it.event == Event.START.name })
        assertTrue(finished.steps.single().output.contains("42"))
        assertEquals(State.RETRYING, f.store.get(retry)?.state)
        assertEquals(State.QUEUED, f.store.get(dependent)?.state)
        assertEquals(0, f.store.get(dependent)?.steps?.single()?.attempts)
        assertEquals(WorkInfo.State.ENQUEUED, f.wm.getWorkInfoById(old.id).get(3, TimeUnit.SECONDS)?.state)
        assertTrue(f.wakes().any { it.id !in f.previousWakes && it.state == WorkInfo.State.ENQUEUED })
    }

    @Test fun aDeferredRetryActuallyRunsWhenItsClockWakeArrives() = isolated { f ->
        val retry = f.queue("CLOCK")
        val retryAt = System.currentTimeMillis() + 3_000L
        f.defer(retry, retryAt)
        ExecutionTasks.schedule(f.context)
        waitFor { f.store.get(retry)?.state == State.COMPLETED }
        val step = requireNotNull(f.store.get(retry)).steps.single()
        assertEquals(1, step.attempts)
        assertTrue(step.output.contains("42"))
        assertTrue(requireNotNull(step.startedAt) >= retryAt)
        waitFor { f.wakes().any { it.id !in f.previousWakes && it.state == WorkInfo.State.SUCCEEDED } }
    }

    private fun waitFor(ready: () -> Boolean) {
        val end = SystemClock.elapsedRealtime() + 30_000L
        while (SystemClock.elapsedRealtime() < end) {
            if (ready()) return
            SystemClock.sleep(80L)
        }
        assertTrue("Scheduling condition did not become true", ready())
    }
}
