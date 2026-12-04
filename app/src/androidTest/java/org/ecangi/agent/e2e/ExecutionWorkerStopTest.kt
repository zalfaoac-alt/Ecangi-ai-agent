package org.ecangi.agent.e2e

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.testing.TestListenableWorkerBuilder
import org.ecangi.agent.iaaa.execution.ExecutionStore
import org.ecangi.agent.iaaa.execution.ExecutionTasks
import org.ecangi.agent.iaaa.execution.ExecutionWorker
import org.ecangi.agent.iaaa.execution.TaskMachine
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Audit F14: the real background worker, built by WorkManager's test builder, obeys the owner's saved Stop. */
@RunWith(AndroidJUnit4::class)
class ExecutionWorkerStopTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun aStoppedPhoneLeavesABackgroundTaskUntouched() {
        ScreenPolicy.attach(context)
        val wasStopped = ScreenPolicy.stopped.get()
        ScreenPolicy.stopAll(byOwner = true)
        val store = ExecutionTasks.store(context)
        val task = store.create("synthetic stop fixture", "offline test", listOf(
            ExecutionStore.Step("s", "compute", "arithmetic", """{"operation":"add","a":1,"b":2}""", "works")))
        try {
            assertTrue(context.getSharedPreferences("eagle_stop", 0).getBoolean("stopped", false))
            assertNotNull(store.apply(task.id, TaskMachine.Event.QUEUE))
            TestListenableWorkerBuilder<ExecutionWorker>(context).build().startWork().get(30, java.util.concurrent.TimeUnit.SECONDS)
            val saved = requireNotNull(store.get(task.id))
            assertEquals(TaskMachine.State.PAUSED, saved.state)
            assertEquals(0, saved.steps.single().attempts)
            assertNull(saved.lease)
        } finally {
            org.ecangi.agent.iaaa.execution.TaskRunner.cancel(store, task.id)
            store.delete(task.id)
            context.getSystemService(android.app.NotificationManager::class.java)
                ?.cancel(("exec:" + task.id).hashCode() and Int.MAX_VALUE)
            if (!wasStopped) ScreenPolicy.resume(byOwner = true)
        }
    }
}
