package org.ecangi.agent.iaaa.execution

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.NativeToolCall
import org.ecangi.agent.iaaa.ReturnedToolResult
import org.ecangi.agent.iaaa.deepmemory.DeviceKey
import org.junit.*
import org.junit.Assert.*
import org.junit.rules.TemporaryFolder
import java.io.File
import javax.crypto.spec.SecretKeySpec

class D2WebReceiptStatusTest {
    @get:Rule val folder = TemporaryFolder()
    @Before fun installKey() { DeviceKey.override = { SecretKeySpec(ByteArray(32) { 12 }, "AES") } }
    @After fun resetKey() { DeviceKey.override = null }

    @Test fun failedSearchWithPartialHitsCannotBecomeADurablyVerifiedStep() = runBlocking<Unit> {
        val file = File(folder.root, "tasks.json")
        val store = ExecutionStore(file) { 1000L }
        val step = ExecutionStore.Step("search", "search", "web_search", """{"query":"fixture"}""", "usable results")
        val task = store.create("search", "search", listOf(step))
        requireNotNull(store.apply(task.id, TaskMachine.Event.QUEUE))
        val failure = """{"ok":false,"results":[{"url":"https://fixture.example/result"}]}"""
        val direct = ReturnedToolResult.record(NativeToolCall("search", step.tool, step.args), failure)
        assertTrue(direct.transportSuccess)
        assertFalse(direct.success)
        val outcome = TaskRunner.advance(store, task.id, "D2-local-fixture",
            TaskRunner.Env(attended = false, stopped = false, now = 1000L)) { name, _ ->
            assertEquals("web_search", name)
            true to failure // transport returned normally; no live web provider
        }
        val persisted = requireNotNull(ExecutionStore(file) { 1000L }.get(task.id))
        assertEquals("audit=${persisted.audit.last()} step=${persisted.steps.single().state}",
            TaskRunner.Outcome.FAILED, outcome)
        assertEquals(TaskMachine.State.FAILED, persisted.state)
        assertFalse(StepVerifier.allVerified(persisted))
        assertEquals(failure, persisted.steps.single().output)
    }

    @Test fun explicitPageFailureOrIncompleteEnvelopeCannotBeVerified() {
        val invalid = listOf(
            """{"success":false,"sourceId":"s1","text":"partial fixture"}""",
            """{"status":"failed","sourceId":"s1","text":"partial fixture"}""",
            """{"sourceId":"s1"}""",
            """{"sourceId":12,"text":"fixture"}""",
            """{"sourceId":"s1","text":"fixture"} trailing"""
        )
        invalid.forEach { output ->
            assertEquals(output, StepVerifier.Status.FAILED, StepVerifier.verify("read_web_page", true, output).status)
        }
        assertEquals(StepVerifier.Status.VERIFIED, StepVerifier.verify("read_web_page", true,
            """{"success":true,"sourceId":"s1","text":"usable fixture"}""").status)
        assertEquals(StepVerifier.Status.VERIFIED, StepVerifier.verify("web_search", true,
            """{"results":[{"url":"https://fixture.example/result"}]}""").status)
        assertEquals(StepVerifier.Status.FAILED, StepVerifier.verify("web_search", true,
            """{"results":[]}""").status)
    }
}

