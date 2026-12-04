package org.ecangi.agent.iaaa.execution

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class StepCheckPolicyTest {
    @get:Rule val tmp = TemporaryFolder()
    private val store get() = ExecutionStore(File(tmp.root, "tasks.json"))
    private val arithmetic = ExecutionStore.Step("read", "calculate", "arithmetic",
        """{"operation":"add","a":40,"b":2}""", "arithmetic.result=42")
    private val save = ExecutionStore.Step("write", "save", "save_to_file",
        """{"filename":"result.txt","content":"hello"}""", StepCheckPolicy.SAVE)
    private val arithmeticReceipt = """{"result":42}"""
    private val saveReceipt = """{"saved":true,"filename":"result.txt","bytes":5,"readBack":true,"verification":"content","content_verified":true,"sha256":"2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824"}"""
    private val env = TaskRunner.Env(attended = true, stopped = false, now = 100L)

    private fun queued(vararg steps: ExecutionStore.Step): String {
        val created = store.create("offline test", "synthetic", steps.toList())
        assertNotNull(store.apply(created.id, TaskMachine.Event.QUEUE))
        return created.id
    }

    @Test fun explicitArithmeticCheckMustMatchReceiptAndIndependentlyComputedArguments() {
        assertTrue(StepVerifier.verifyStep(arithmetic, true, arithmeticReceipt).verified)
        assertFalse(StepVerifier.verifyStep(arithmetic.copy(check = "arithmetic.result=43"), true, arithmeticReceipt).verified)
        assertFalse(StepVerifier.verifyStep(arithmetic, true, """{"result":43}""").verified)
        assertFalse(StepVerifier.verifyStep(arithmetic.copy(args = """{"operation":"add","a":40,"b":3}"""), true, arithmeticReceipt).verified)
        assertFalse(StepVerifier.verifyStep(arithmetic.copy(check = "arithmetic.result=42 or ask me"), true, arithmeticReceipt).verified)
        assertFalse(StepVerifier.verifyStep(arithmetic.copy(check = "arithmetic.result=42"), true, """{"result":"NaN"}""").verified)
        assertFalse(StepVerifier.verifyStep(arithmetic, true, arithmeticReceipt + " trailing characters").verified)
        assertFalse(StepVerifier.verifyStep(arithmetic.copy(args = """{"operation":"add","a":9007199254740992,"b":0}""",
            check = "arithmetic.result=9007199254740993"), true, """{"result":9007199254740992}""").verified)
    }

    @Test fun wrongFileMissingDigestWrongDigestAndStructuralProofDoNotPassTextCheck() {
        assertTrue(StepVerifier.verifyStep(save, true, saveReceipt).verified)
        for (bad in listOf(saveReceipt.replace("result.txt", "other.txt"),
            saveReceipt.replace("2cf24dba5f", "acf24dba5f"),
            saveReceipt.replace("content_verified", "unrelated"),
            saveReceipt.replace("\"content\"", "\"structural\""),
            saveReceipt.replace("\"bytes\":5", "\"bytes\":7"))) {
            assertFalse(StepVerifier.verifyStep(save, true, bad).verified)
        }
    }

    @Test fun webResultAndResearchChecksRequireTheirSpecificEvidence() {
        val search = arithmetic.copy(tool = "web_search", check = StepCheckPolicy.SEARCH)
        assertTrue(StepVerifier.verifyStep(search, true, """{"results":[{"url":"https://example.org"}]}""").verified)
        assertFalse(StepVerifier.verifyStep(search, true, """{"results":[{}]}""").verified)
        assertFalse(StepVerifier.verifyStep(search.copy(check = "three independent sources"), true,
            """{"results":[{"url":"https://example.org"}]}""").verified)
        val research = arithmetic.copy(tool = ResearchStep.TOOL, check = ResearchTasks.CHECK)
        val valid = """{"citations":[{"sourceId":"S1","text":"Literal.","quote":"Literal."}],"discarded":0}"""
        assertTrue(StepVerifier.verifyStep(research, true, valid).verified)
        assertFalse(StepVerifier.verifyStep(research, true, valid.replace("\"discarded\":0", "\"discarded\":1")).verified)
        assertFalse(StepVerifier.verifyStep(research, true, valid.replace("\"quote\":\"Literal.\"", "\"quote\":\"Paraphrase.\"")).verified)
    }

    @Test fun unknownLastCheckWaitsForOwnerWithoutRepeatingTheWrite() = runBlocking {
        val id = queued(save.copy(check = "contains a translated conclusion in French"))
        var effects = 0
        val write: StepExecutor = { _, _ -> effects++; true to saveReceipt }
        assertEquals(TaskRunner.Outcome.AWAITING_CONFIRMATION, TaskRunner.advance(store, id, "one", env, write))
        val reopened = store.get(id)!!
        assertFalse(StepVerifier.allVerified(reopened))
        assertEquals(ExecutionStore.StepState.EXECUTED, reopened.steps.single().state)
        assertTrue(StepVerifier.report(reopened).contains("contains a translated conclusion in French"))
        assertEquals(TaskRunner.Outcome.NOTHING, TaskRunner.advance(store, id, "two", env, write))
        assertEquals(1, effects)
        assertTrue(TaskRunner.acceptResult(store, id))
        assertTrue(store.get(id)!!.resultConfirmed)
        assertFalse(StepVerifier.allVerified(store.get(id)!!))
    }

    @Test fun mismatchedEarlierCheckNeverStartsTheFollowingWrite() = runBlocking {
        val id = queued(arithmetic.copy(check = "arithmetic.result=49"), save)
        assertEquals(TaskRunner.Outcome.FAILED, TaskRunner.advance(store, id, "one", env) { _, _ -> true to arithmeticReceipt })
        assertEquals(0, store.get(id)!!.steps[1].attempts)
        assertEquals(TaskRunner.Outcome.NOTHING, TaskRunner.advance(store, id, "two", env) { _, _ ->
            error("The dependent synthetic write must not start")
        })
    }

    @Test fun previouslyVerifiedFlagWithoutMatchingEvidenceDoesNotAuthorizeAQueuedWrite() = runBlocking {
        val id = queued(arithmetic, save)
        assertNotNull(store.apply(id, TaskMachine.Event.START))
        assertNotNull(store.apply(id, TaskMachine.Event.STEP_DONE) { task ->
            task.copy(next = 1, steps = listOf(arithmetic.copy(state = ExecutionStore.StepState.DONE,
                verified = true, output = """{"result":999}"""), save))
        })
        assertFalse(StepVerifier.allVerified(store.get(id)!!.copy(steps = store.get(id)!!.steps.take(1))))
        assertEquals(TaskRunner.Outcome.FAILED, TaskRunner.advance(store, id, "new", env) { _, _ ->
            error("Pre-upgrade invalid evidence must not authorize the write")
        })
        assertEquals(0, store.get(id)!!.steps[1].attempts)
    }

    @Test fun oldCompletedFlagsForAnUnknownCheckAndEmptyPlansAreNotProof() {
        val old = arithmetic.copy(check = "all requested totals exactly correct", state = ExecutionStore.StepState.DONE,
            verified = true, output = arithmeticReceipt)
        val task = ExecutionStore.Task("old", "old", "old", TaskMachine.State.COMPLETED, listOf(old))
        assertFalse(StepVerifier.allVerified(task))
        assertTrue(StepVerifier.report(task).contains("غير مُثبت"))
        assertFalse(StepVerifier.allVerified(task.copy(steps = emptyList())))
        assertFalse(StepVerifier.allDone(task.copy(steps = emptyList())))
    }
}
