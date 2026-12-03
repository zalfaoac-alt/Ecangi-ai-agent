package org.ecangi.agent.e2e

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.testing.TestListenableWorkerBuilder
import org.ecangi.agent.iaaa.execution.ExecutionStore
import org.ecangi.agent.iaaa.execution.ExecutionTasks
import org.ecangi.agent.iaaa.execution.ExecutionWorker
import org.ecangi.agent.iaaa.execution.TaskMachine
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Audit F14: the real background worker, built by WorkManager's test builder, obeys the owner's saved Stop. */
@RunWith(AndroidJUnit4::class)
class ExecutionWorkerStopTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun aStoppedPhoneLeavesABackgroundTaskUntouched() {
        ScreenPolicy.stopped.set(true)
        try {
            val store = ExecutionTasks.store(context)
            val task = store.create("goal", "owner words", listOf(ExecutionStore.Step("s", "read", "web_search", "{}", "works")))
            store.apply(task.id, TaskMachine.Event.QUEUE)
            TestListenableWorkerBuilder<ExecutionWorker>(context).build().startWork().get()
            val state = requireNotNull(store.get(task.id)).state
            assertTrue(state == TaskMachine.State.PAUSED || state == TaskMachine.State.QUEUED)
            assertFalse(state == TaskMachine.State.COMPLETED || state == TaskMachine.State.RUNNING)
        } finally {
            ScreenPolicy.stopped.set(false)
        }
    }
}
