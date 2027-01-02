package org.ecangi.agent.iaaa.execution

import org.ecangi.agent.iaaa.execution.TaskMachine.State
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class TaskDispatchFenceTest {
    @Before fun useFixtureKey() {
        org.ecangi.agent.iaaa.deepmemory.DeviceKey.override = {
            javax.crypto.spec.SecretKeySpec(ByteArray(32) { 42 }, "AES")
        }
    }

    @After fun clearFixtureKey() { org.ecangi.agent.iaaa.deepmemory.DeviceKey.override = null }

    @get:Rule val tmp = TemporaryFolder()

    @Test fun holdsRecordedAttemptsButAllowsANewerAttemptAndDifferentTask() {
        val file = File(tmp.root, "dispatch")
        val step = ExecutionStore.Step("note-step", "note", "remember", "{}", "", attempts = 1)
        val task = ExecutionStore.Task("t1", "note", "", State.RUNNING, listOf(step))
        assertTrue(TaskDispatchFence(file).spend(task, step))
        assertFalse(TaskDispatchFence(file).spend(task, step))
        assertTrue(TaskDispatchFence(file).spend(task, step.copy(attempts = 2)))
        assertFalse(TaskDispatchFence(file).spend(task, step))
        assertTrue(TaskDispatchFence(file).spend(task.copy(id = "t2"), step))
    }

    @Test fun aMissingPrimaryWithAnOlderRecordCannotBeUsed() {
        val file = File(tmp.root, "dispatch")
        val step = ExecutionStore.Step("note-step", "note", "remember", "{}", "", attempts = 1)
        val task = ExecutionStore.Task("t1", "note", "", State.RUNNING, listOf(step))
        assertTrue(TaskDispatchFence(file).spend(task, step))
        assertTrue(TaskDispatchFence(file).spend(task, step.copy(attempts = 2)))
        assertTrue(file.delete())
        assertTrue(File(file.path + ".prev").exists())
        assertThrows(IllegalStateException::class.java) { TaskDispatchFence(file).spend(task, step.copy(attempts = 3)) }
        assertFalse(file.exists())
    }
}
