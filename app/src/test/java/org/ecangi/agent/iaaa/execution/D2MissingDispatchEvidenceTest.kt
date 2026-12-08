package org.ecangi.agent.iaaa.execution

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.FileWriteProof
import org.ecangi.agent.iaaa.deepmemory.DeviceKey
import org.json.JSONObject
import org.junit.*
import org.junit.Assert.*
import org.junit.rules.TemporaryFolder
import java.io.File
import javax.crypto.spec.SecretKeySpec

class D2MissingDispatchEvidenceTest {
    @get:Rule val folder = TemporaryFolder()
    @Before fun installKey() { DeviceKey.override = { SecretKeySpec(ByteArray(32) { 28 }, "AES") } }
    @After fun resetKey() { DeviceKey.override = null }

    @Test fun losingAllLedgerCopiesCannotReplayAnOlderApprovedSnapshot() = runBlocking<Unit> {
        val file = File(folder.root, "d2-tasks.json")
        val now = 1000L
        val store = ExecutionStore(file) { now }
        val task = store.create("write once", "write once", listOf(
            ExecutionStore.Step("write", "write", "save_to_file",
                """{"filename":"proof.txt","content":"once"}""", "verify exact bytes")
        ))
        requireNotNull(store.apply(task.id, TaskMachine.Event.QUEUE))
        val env = TaskRunner.Env(true, false, now)
        assertEquals(TaskRunner.Outcome.WAITING_APPROVAL, TaskRunner.advance(store, task.id, "first", env) {
            _, _ -> error("approval required")
        })
        assertTrue(TaskRunner.approve(store, task.id, now))
        val oldApprovedSnapshot = file.readBytes()
        val simulatedEffect = File(folder.root, "effect.log")
        val dispatch: StepExecutor = { _, args ->
            simulatedEffect.appendText("dispatch\n")
            val bytes = args.getString("content").toByteArray(Charsets.UTF_8)
            true to JSONObject().put("saved", true).put("filename", "proof.txt")
                .put("bytes", bytes.size).put("readBack", true)
                .put("content_sha256", FileWriteProof.digest(bytes)).toString()
        }
        assertEquals(TaskRunner.Outcome.COMPLETED, TaskRunner.advance(store, task.id, "first", env, dispatch))
        assertEquals(listOf("dispatch"), simulatedEffect.readLines())
        // Fault injection is on the fixture only: old portable task data returns without any dispatch copies.
        val ledgerPrefix = file.name + ".dispatch"
        assertTrue(File(file.path + ".dispatch").isFile)
        folder.root.listFiles()!!.filter { it.name == ledgerPrefix || it.name in
            listOf("$ledgerPrefix.prev", "$ledgerPrefix.tmp", "$ledgerPrefix.prev.tmp") }
            .forEach { check(it.delete()) }
        file.writeBytes(oldApprovedSnapshot)
        val reopened = ExecutionStore(file) { now }
        val outcome = TaskRunner.advance(reopened, task.id, "after-process-restart", env, dispatch)
        assertEquals("Outcome=$outcome after loss of dispatch evidence", listOf("dispatch"), simulatedEffect.readLines())
        assertEquals(TaskRunner.Outcome.UNKNOWN, outcome)
        val held = requireNotNull(ExecutionStore(file) { now }.get(task.id))
        assertEquals(TaskMachine.State.OUTCOME_UNKNOWN, held.state)
    }

    @Test fun legacyLedgerKeepsItsMarksWhenInitializationWitnessIsAdded() {
        val ledger = File(folder.root, "legacy.dispatch")
        val step = ExecutionStore.Step("a", "write", "remember", "{}", "", attempts = 1)
        val task = ExecutionStore.Task("legacy", "write", "", TaskMachine.State.RUNNING, listOf(step))
        assertTrue(TaskDispatchFence(ledger).spend(task, step))
        val marker = File(ledger.path + ".initialized")
        assertTrue(marker.delete()) // simulate pre-upgrade contents with a valid existing ledger
        assertFalse(TaskDispatchFence(ledger).spend(task, step))
        assertTrue(TaskDispatchFence(ledger).spend(task, step.copy(attempts = 2)))
        assertTrue(marker.isFile)
        assertFalse(TaskDispatchFence(ledger).spend(task, step))
    }

    @Test fun crashBetweenWitnessAndLedgerCannotMakeTheNextDispatchLookNew() {
        val ledger = File(folder.root, "interrupted.dispatch")
        assertTrue(File(ledger.path + ".initialized").createNewFile())
        val step = ExecutionStore.Step("a", "write", "remember", "{}", "", attempts = 1)
        val task = ExecutionStore.Task("crashed", "write", "", TaskMachine.State.RUNNING, listOf(step))
        assertTrue(TaskDispatchFence(ledger).mayHaveSpent(task, step))
        assertThrows(IllegalStateException::class.java) { TaskDispatchFence(ledger).spend(task, step) }
        assertFalse(ledger.exists())
    }

    @Test fun fullLedgerNeverEvictsExistingProtectionForANewDispatch() {
        val ledger = File(folder.root, "full.dispatch")
        val payload = JSONObject()
        for (i in 0 until 10_000) payload.put(i.toString(16).padStart(64, '0'), 1)
        org.ecangi.agent.iaaa.deepmemory.SecureJson.write(ledger, payload.toString())
        val before = ledger.readBytes()
        val step = ExecutionStore.Step("a", "write", "remember", "{}", "", attempts = 1)
        val task = ExecutionStore.Task("new", "write", "", TaskMachine.State.RUNNING, listOf(step))
        assertFalse(TaskDispatchFence(ledger).spend(task, step))
        assertArrayEquals(before, ledger.readBytes())
    }
}
