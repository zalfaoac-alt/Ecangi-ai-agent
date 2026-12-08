package org.ecangi.agent.iaaa.execution

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.ArithmeticNativeTool
import org.ecangi.agent.iaaa.FileWriteProof
import org.ecangi.agent.iaaa.deepmemory.DeviceKey
import org.json.JSONObject
import org.junit.*
import org.junit.Assert.*
import org.junit.rules.TemporaryFolder
import java.io.File
import javax.crypto.spec.SecretKeySpec

class D2PrerequisiteEvidenceTest {
    @get:Rule val folder = TemporaryFolder()
    private val now = 1000L
    private val attended = TaskRunner.Env(true, false, now)
    @Before fun installKey() {
        DeviceKey.override = { SecretKeySpec(ByteArray(32) { 18 }, "AES") }
    }
    @After fun resetKey() { DeviceKey.override = null }

    private fun save(id: String, filename: String, content: String) = ExecutionStore.Step(
        id, id, "save_to_file", JSONObject().put("filename", filename).put("content", content).toString(), "verify write"
    )
    private fun arithmetic() = ExecutionStore.Step(
        "arithmetic", "calculate", "arithmetic", """{"operation":"add","a":1,"b":2}""", "three"
    )
    private fun pdf() = save("prepare report", "report.pdf", "Original report text")
    private fun pdfReceipt() = """{"saved":true,"filename":"report.pdf","bytes":128,"readBack":true}"""
    private fun savedTxt(args: JSONObject): String {
        val text = args.getString("content").toByteArray(Charsets.UTF_8)
        return JSONObject().put("saved", true).put("filename", args.getString("filename"))
            .put("bytes", text.size).put("readBack", true).put("content_sha256", FileWriteProof.digest(text)).toString()
    }
    private suspend fun start(store: ExecutionStore, steps: List<ExecutionStore.Step>): String {
        val created = store.create("execute trial plan", "execute the report workflow", steps)
        val id = created.id
        requireNotNull(store.apply(id, TaskMachine.Event.QUEUE))
        assertEquals(TaskRunner.Outcome.WAITING_APPROVAL, TaskRunner.advance(store, id, "first", attended) {
            _, _ -> error("approval must precede dispatch")
        })
        assertTrue(TaskRunner.approve(store, id, now))
        return id
    }

    @Test fun sharedPlanApprovalCannotSubstituteForMissingPrerequisiteProofAfterReopen() = runBlocking<Unit> {
        val storeFile = File(folder.root, "main.json")
        val store = ExecutionStore(storeFile) { now }
        val id = start(store, listOf(pdf(), save("publish verification", "verified.txt", "PDF contents verified")))
        assertEquals(TaskRunner.Outcome.STEP_DONE, TaskRunner.advance(store, id, "first", attended) { _, args ->
            assertEquals("report.pdf", args.getString("filename"))
            true to pdfReceipt()
        })
        val reopened = ExecutionStore(storeFile) { now }
        assertEquals(ExecutionStore.StepState.EXECUTED, requireNotNull(reopened.get(id)).steps.first().state)
        val effect = File(folder.root, "verified.txt")
        var laterCalls = 0
        val dispatch: StepExecutor = { _, args ->
            laterCalls++
            effect.writeText(args.getString("content"))
            true to savedTxt(args)
        }
        val outcome = TaskRunner.advance(reopened, id, "second", attended, dispatch)
        assertEquals("later calls=$laterCalls, dependent file exists=${effect.exists()}",
            TaskRunner.Outcome.PAUSED, outcome)
        val blocked = requireNotNull(ExecutionStore(storeFile) { now }.get(id))
        assertEquals(TaskMachine.State.PAUSED, blocked.state)
        assertEquals(ExecutionStore.StepState.PENDING, blocked.steps.last().state)
        assertFalse(effect.exists())
        assertEquals(0, laterCalls)
        requireNotNull(reopened.apply(id, TaskMachine.Event.RESUME))
        assertEquals(TaskRunner.Outcome.PAUSED, TaskRunner.advance(reopened, id, "third", attended, dispatch))
        assertEquals(0, laterCalls)
        assertFalse(effect.exists())
        assertEquals(0, requireNotNull(reopened.get(id)).steps.last().attempts)

        val independent = start(reopened, listOf(save("independent", "independent.txt", "unrelated")))
        val independentFile = File(folder.root, "independent.txt")
        assertEquals(TaskRunner.Outcome.COMPLETED,
            TaskRunner.advance(reopened, independent, "independent", attended) { _, args ->
                independentFile.writeText(args.getString("content"))
                true to savedTxt(args)
            })
        assertEquals("unrelated", independentFile.readText())
        assertFalse(effect.exists())
    }

    @Test fun newApprovalOfLaterChangeDoesNotProveEarlierStep() = runBlocking<Unit> {
        val store = ExecutionStore(File(folder.root, "per-operation.json")) { now }
        val dial = ExecutionStore.Step("dial", "dial", "dial", "{}", "call completion")
        val id = start(store, listOf(dial, save("record", "record.txt", "call complete")))
        assertEquals(TaskRunner.Outcome.STEP_DONE, TaskRunner.advance(store, id, "first", attended) { name, _ ->
            assertEquals("dial", name)
            true to """{"ok":true}"""
        })
        var unexpectedDispatch = false
        val never: StepExecutor = { _, _ -> unexpectedDispatch = true; false to "unexpected test dispatch" }
        assertEquals(TaskRunner.Outcome.WAITING_APPROVAL, TaskRunner.advance(store, id, "second", attended, never))
        assertTrue(TaskRunner.approve(store, id, now))
        assertEquals(TaskRunner.Outcome.PAUSED, TaskRunner.advance(store, id, "third", attended, never))
        assertFalse(unexpectedDispatch)
        assertEquals(0, requireNotNull(store.get(id)).steps.last().attempts)
    }

    @Test fun aReadInTheSamePlanStillRunsAfterAnUnverifiedStep() = runBlocking<Unit> {
        val store = ExecutionStore(File(folder.root, "read.json")) { now }
        val id = start(store, listOf(pdf(), arithmetic()))
        assertEquals(TaskRunner.Outcome.STEP_DONE, TaskRunner.advance(store, id, "first", attended) { _, _ -> true to pdfReceipt() })
        assertEquals(TaskRunner.Outcome.COMPLETED, TaskRunner.advance(store, id, "second", attended) { name, args ->
            assertEquals("arithmetic", name)
            true to ArithmeticNativeTool().execute(args)
        })
        val task = requireNotNull(store.get(id))
        assertEquals(ExecutionStore.StepState.EXECUTED, task.steps.first().state)
        assertTrue(task.steps.last().verified == true)
        assertFalse(StepVerifier.allVerified(task))
    }

    @Test fun verifiedPrerequisiteAndExplicitApprovalStillAllowConsequentialStep() = runBlocking<Unit> {
        val store = ExecutionStore(File(folder.root, "control.json")) { now }
        val id = start(store, listOf(save("write data", "data.txt", "original"), save("mark", "done.txt", "verified")))
        assertEquals(TaskRunner.Outcome.STEP_DONE,
            TaskRunner.advance(store, id, "first", attended) { _, args -> true to savedTxt(args) })
        assertEquals(TaskRunner.Outcome.COMPLETED,
            TaskRunner.advance(store, id, "second", attended) { _, args -> true to savedTxt(args) })
        assertTrue(StepVerifier.allVerified(requireNotNull(store.get(id))))
    }
}

