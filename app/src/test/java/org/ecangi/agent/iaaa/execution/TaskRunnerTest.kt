package org.ecangi.agent.iaaa.execution

import org.ecangi.agent.iaaa.photos.PhotoMoveReceipt
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.deepmemory.SecureJson
import org.ecangi.agent.iaaa.execution.TaskMachine.State
import org.ecangi.agent.iaaa.execution.TaskRunner.Outcome
import org.junit.Assert.*
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class TaskRunnerTest {
    @Before fun useFixtureKey() {
        org.ecangi.agent.iaaa.deepmemory.DeviceKey.override = {
            javax.crypto.spec.SecretKeySpec(ByteArray(32) { 42 }, "AES")
        }
    }

    @After fun clearFixtureKey() { org.ecangi.agent.iaaa.deepmemory.DeviceKey.override = null }

    @get:Rule val tmp = TemporaryFolder()
    private var clock = 1_000L
    private val store by lazy { ExecutionStore(File(tmp.root, "tasks.json")) { clock } }
    private val present = TaskRunner.Env(attended = true, stopped = false, now = 1_000L)
    private val away = present.copy(attended = false)
    private val calls = mutableListOf<String>()
    private fun exec(vararg results: Pair<Boolean, String>): StepExecutor {
        val queue = ArrayDeque(results.toList())
        return { tool, _ -> calls += tool; queue.removeFirst() }
    }
    private fun step(tool: String) = ExecutionStore.Step("id-$tool", "do $tool", tool,
        when (tool) {
            "save_to_file" -> """{"filename":"a.txt","content":"Test content"}"""
            "arithmetic" -> """{"operation":"multiply","a":6,"b":7}"""
            else -> "{}"
        }, "works")
    private fun queued(vararg tools: String): String {
        val t = store.create("goal", "owner words", tools.map(::step))
        store.apply(t.id, TaskMachine.Event.QUEUE); return t.id
    }
    private fun photoQueued(count: Int, vararg following: String): String {
        val args = """{"ids":[${(1..count).joinToString(",")}],"album":"Trip"}"""
        val t = store.create("goal", "owner words", listOf(step("photos_move").copy(args = args)) + following.map(::step))
        store.apply(t.id, TaskMachine.Event.QUEUE)
        return t.id
    }
    private val searchOk = true to """{"results":[{"url":"https://a.b"}]}"""
    private fun saved(name: String, content: String = "Test content"): Pair<Boolean, String> {
        val bytes = content.toByteArray(Charsets.UTF_8)
        return true to org.json.JSONObject().put("saved", true).put("filename", name)
            .put("bytes", bytes.size).put("readBack", true)
            .put("content_sha256", org.ecangi.agent.iaaa.FileWriteProof.digest(bytes)).toString()
    }
    private val savedOk = saved("a.txt")

    @Test fun cancelAfterDispatchPreservesAnyUncertainEffectAfterReopen() = runBlocking {
        val id = queued("save_to_file")
        assertEquals(Outcome.WAITING_APPROVAL, TaskRunner.advance(store, id, "panel", present, exec()))
        assertTrue(TaskRunner.approve(store, id, clock))
        val output = File(tmp.root, "a.txt")
        var invocations = 0
        val executor: StepExecutor = { tool, _ ->
            assertEquals("save_to_file", tool)
            invocations++
            output.writeText("Test content")
            checkNotNull(store.apply(id, TaskMachine.Event.CANCEL, "cancelled by the owner"))
            saved("a.txt")
        }
        assertEquals(Outcome.NOTHING, TaskRunner.advance(store, id, "panel", present, executor))
        val reopened = ExecutionStore(File(tmp.root, "tasks.json")) { clock }
        assertEquals("Test content", output.readText())
        assertEquals(Outcome.NOTHING, TaskRunner.advance(reopened, id, "after restart", present, executor))
        assertEquals(1, invocations)
        assertEquals(State.OUTCOME_UNKNOWN, reopened.get(id)?.state)
        assertEquals(ExecutionStore.StepState.OUTCOME_UNKNOWN, reopened.get(id)?.current?.state)
    }

    @Test fun aNonCooperativeLateReceiptCannotTurnCancelledWorkIntoSuccess() = runBlocking {
        val id = queued("save_to_file")
        assertEquals(Outcome.WAITING_APPROVAL, TaskRunner.advance(store, id, "panel", present, exec()))
        assertTrue(TaskRunner.approve(store, id, clock))
        val output = File(tmp.root, "an-observed-effect.txt")
        val run = launch {
            TaskRunner.advance(store, id, "panel", present) { _, _ ->
                output.writeText("effect already occurred")
                currentCoroutineContext().cancel()
                savedOk // A synchronous adapter can still return after cancellation.
            }
        }
        run.join()
        assertTrue(output.exists())
        val reopened = ExecutionStore(File(tmp.root, "tasks.json")) { clock }
        assertEquals(State.OUTCOME_UNKNOWN, reopened.get(id)?.state)
        assertEquals(ExecutionStore.StepState.OUTCOME_UNKNOWN, reopened.get(id)?.current?.state)
    }

    @Test fun cancellationBeforeClaimPreventsTheConsequentialExecutor() = runBlocking {
        val id = queued("save_to_file")
        assertEquals(Outcome.WAITING_APPROVAL, TaskRunner.advance(store, id, "panel", present, exec()))
        assertTrue(TaskRunner.approve(store, id, clock))
        val cancelBeforeClaim = present.copy(stopNow = {
            if (store.get(id)?.state == State.RUNNING)
                assertEquals(State.CANCELLED, store.apply(id, TaskMachine.Event.CANCEL)?.state)
            false
        })
        val never: StepExecutor = { _, _ -> throw AssertionError("cancelled action reached executor") }
        assertEquals(Outcome.NOTHING, TaskRunner.advance(store, id, "panel", cancelBeforeClaim, never))
        assertEquals(State.CANCELLED, store.get(id)?.state)
        assertFalse(File(tmp.root, "tasks.json.dispatch").exists())
    }

    @Test fun repeatedCancellationCannotEraseAnUnresolvedEffect() = runBlocking {
        val id = queued("save_to_file")
        assertEquals(Outcome.WAITING_APPROVAL, TaskRunner.advance(store, id, "panel", present, exec()))
        assertTrue(TaskRunner.approve(store, id, clock))
        val executor: StepExecutor = { _, _ ->
            assertEquals(State.OUTCOME_UNKNOWN, store.apply(id, TaskMachine.Event.CANCEL)?.state)
            assertNull(store.apply(id, TaskMachine.Event.CANCEL))
            saved("a.txt")
        }
        assertEquals(Outcome.NOTHING, TaskRunner.advance(store, id, "panel", present, executor))
        val reopened = ExecutionStore(File(tmp.root, "tasks.json")) { clock }
        assertEquals(State.OUTCOME_UNKNOWN, reopened.get(id)?.state)
        assertNull(reopened.apply(id, TaskMachine.Event.RESUME))
        assertEquals(Outcome.NOTHING, TaskRunner.advance(reopened, id, "worker", away, exec()))
    }

    @Test fun cancellationWithADamagedDispatchLedgerDoesNotAssumeNoEffect() = runBlocking {
        val id = queued("save_to_file")
        assertEquals(Outcome.WAITING_APPROVAL, TaskRunner.advance(store, id, "panel", present, exec()))
        assertTrue(TaskRunner.approve(store, id, clock))
        val ledger = File(tmp.root, "tasks.json.dispatch")
        val executor: StepExecutor = { _, _ ->
            ledger.writeText("damaged fixture")
            assertEquals(State.OUTCOME_UNKNOWN, store.apply(id, TaskMachine.Event.CANCEL)?.state)
            saved("a.txt")
        }
        assertEquals(Outcome.NOTHING, TaskRunner.advance(store, id, "panel", present, executor))
        assertEquals("damaged fixture", ledger.readText())
        val reopened = ExecutionStore(File(tmp.root, "tasks.json")) { clock }
        assertEquals(State.OUTCOME_UNKNOWN, reopened.get(id)?.state)
        assertEquals(Outcome.NOTHING, TaskRunner.advance(reopened, id, "worker", away, exec()))
    }

    @Test fun readingStepsRunAloneAndTheTaskIsVerifiedAtTheEnd() = runBlocking {
        val id = queued("web_search", "arithmetic")
        assertEquals(Outcome.STEP_DONE, TaskRunner.advance(store, id, "w", away, exec(searchOk)))
        assertEquals(Outcome.COMPLETED, TaskRunner.advance(store, id, "w", away, exec(true to """{"result":42}""")))
        val t = store.get(id)!!
        assertEquals(State.COMPLETED, t.state); assertTrue(t.report.contains("✓ 2."))
        assertEquals(listOf("PLAN_READY", "QUEUE", "START", "STEP_DONE", "START", "ALL_DONE", "VERIFIED"), t.audit.map { it.event })
    }

    @Test fun privateReadStepsCannotReachTheExecutorWhenUnattended() = runBlocking {
        val privateTools = listOf("recall", "read_saved_file", "read_document", "project_list", "list_schedules")
        for (tool in privateTools) {
            val id = queued(tool)
            val never: StepExecutor = { _, _ -> throw AssertionError("$tool reached the unattended executor") }
            assertEquals(tool, Outcome.WAITING_APPROVAL, TaskRunner.advance(store, id, "background", away, never))
            assertEquals(tool, State.WAITING_FOR_APPROVAL, store.get(id)!!.state)
            assertEquals(tool, 0, store.get(id)!!.current!!.attempts)
            assertTrue(tool, TaskRunner.approve(store, id, now = 5))
            assertEquals(tool, Outcome.WAITING_APPROVAL, TaskRunner.advance(store, id, "background", away, never))
            assertTrue(tool, TaskRunner.approve(store, id, now = 6))
            TaskRunner.advance(store, id, "foreground", present, exec(false to "synthetic read, no data"))
            assertEquals(tool, listOf(tool), calls.toList())
            calls.clear()
        }
    }

    @Test fun aReversibleStepWaitsForOneApprovalPerTask() = runBlocking {
        val id = queued("save_to_file", "save_to_file")
        assertEquals(Outcome.WAITING_APPROVAL, TaskRunner.advance(store, id, "w", present, exec()))
        assertTrue(calls.isEmpty())                                              // nothing ran before his yes
        assertTrue(TaskRunner.approve(store, id, now = 5))
        assertEquals(Outcome.STEP_DONE, TaskRunner.advance(store, id, "w", present, exec(savedOk)))
        assertEquals(Outcome.COMPLETED, TaskRunner.advance(store, id, "w", present, exec(savedOk)))   // no second approval
    }

    @Test fun aReadBackForAnotherFileOrContentCannotCompleteTheTask() = runBlocking {
        listOf(saved("wrong.txt"), saved("a.txt", "Wrong bytes!")).forEach { evidence ->
            val id = queued("save_to_file")
            assertEquals(Outcome.WAITING_APPROVAL, TaskRunner.advance(store, id, "w", present, exec()))
            assertTrue(TaskRunner.approve(store, id, now = 5))
            assertEquals(Outcome.UNKNOWN, TaskRunner.advance(store, id, "w", present, exec(evidence)))
            assertEquals(State.OUTCOME_UNKNOWN, store.get(id)!!.state)
            assertFalse(StepVerifier.allVerified(store.get(id)!!))
            assertEquals(Outcome.NOTHING, TaskRunner.advance(store, id, "w", present, exec()))
        }
    }

    @Test fun anOutwardStepNeedsItsOwnApprovalAndHisPresence() = runBlocking {
        val id = queued("dial")
        TaskRunner.approve(store, id, 0).let { assertFalse(it) }                 // nothing to approve yet
        assertEquals(Outcome.WAITING_APPROVAL, TaskRunner.advance(store, id, "w", present, exec()))
        TaskRunner.approve(store, id, now = 5)
        assertEquals(Outcome.WAITING_APPROVAL, TaskRunner.advance(store, id, "w", away, exec()))    // approved, but nobody is watching
        assertTrue(calls.isEmpty())
        TaskRunner.approve(store, id, now = 6)
        assertEquals(Outcome.COMPLETED, TaskRunner.advance(store, id, "w", present, exec(true to """{"ok":true}""")))
    }

    @Test fun anOpenedDialerDoesNotLabelTheCompletedTaskVerifiedOrUnlockItsDependency() = runBlocking {
        val id = queued("dial")
        assertEquals(Outcome.WAITING_APPROVAL, TaskRunner.advance(store, id, "w", present, exec()))
        assertTrue(TaskRunner.approve(store, id, now = 5))
        val opened = true to """{"opened":"dialer"}"""
        assertEquals(Outcome.COMPLETED, TaskRunner.advance(store, id, "w", present, exec(opened)))
        val completed = store.get(id)!!
        val dependent = store.create("dependent", "owner words", listOf(step("web_search")), dependsOn = listOf(id))
        assertEquals("FINISHED_UNVERIFIED", completed.audit.last().event)
        assertFalse(completed.audit.any { it.event == "VERIFIED" })
        assertFalse(StepVerifier.allVerified(completed))
        assertTrue(completed.report.contains("? 1."))
        assertFalse(TaskOrder.ready(dependent, store.all()))
    }

    @Test fun stopPausesAndOnlyHisResumeContinues() = runBlocking {
        val id = queued("web_search")
        assertEquals(Outcome.PAUSED, TaskRunner.advance(store, id, "w", present.copy(stopped = true), exec()))
        assertEquals(Outcome.NOTHING, TaskRunner.advance(store, id, "w", present, exec(searchOk)))
        assertTrue(calls.isEmpty())
        store.apply(id, TaskMachine.Event.RESUME)
        assertEquals(Outcome.COMPLETED, TaskRunner.advance(store, id, "w", present, exec(searchOk)))
    }

    @Test fun passingFailuresRetryLaterAndThenGiveUpHonestly() = runBlocking {
        val id = queued("web_search")
        assertEquals(Outcome.RETRY_LATER, TaskRunner.advance(store, id, "w", present, exec(false to "SocketTimeoutException: timeout")))
        assertEquals(Outcome.RETRY_LATER, TaskRunner.advance(store, id, "w", present, exec()))   // not due yet: nothing runs
        assertEquals(1, calls.size)
        repeat(RetryPolicy.MAX_ATTEMPTS - 1) { n ->
            val later = present.copy(now = store.get(id)!!.retryAt!!)
            val out = TaskRunner.advance(store, id, "w", later, exec(false to "timeout"))
            assertEquals(if (n == RetryPolicy.MAX_ATTEMPTS - 2) Outcome.FAILED else Outcome.RETRY_LATER, out)
        }
        val t = store.get(id)!!
        assertEquals(State.FAILED, t.state); assertTrue(t.report.contains("✗ 1."))
    }

    @Test fun noNetworkWaitsAndAGateRefusalAsksHim() = runBlocking {
        val a = queued("web_search")
        assertEquals(Outcome.WAITING_RESOURCE, TaskRunner.advance(store, a, "w", present, exec(false to "UnknownHostException")))
        assertEquals(State.WAITING_FOR_RESOURCE, store.get(a)!!.state)
        assertTrue(store.get(a)!!.current!!.output.contains("UnknownHost"))   // what it waits for is kept (P8-007)
        val b = queued("youtube_video")
        assertEquals(Outcome.WAITING_APPROVAL, TaskRunner.advance(store, b, "w", present,
            exec(true to """{"ok":false,"code":"PERMISSION_DENIED","reason":"x"}""")))
    }

    @Test fun aClaimWithoutProofIsNotDoneAndAStepCutShortIsTakenAgain() = runBlocking {
        val id = queued("save_to_file")
        assertEquals(Outcome.WAITING_APPROVAL, TaskRunner.advance(store, id, "w", present, exec()))
        assertTrue(TaskRunner.approve(store, id, 1))
        assertEquals(Outcome.FAILED, TaskRunner.advance(store, id, "w", present, exec(true to "I saved it, trust me")))
        val again = queued("web_search")
        store.apply(again, TaskMachine.Event.START) { it.copy(lease = "dead-worker") }
        assertEquals(0, TaskRunner.recover(store, now = 2_000))                  // a fresh lease may still be alive
        assertEquals(1, TaskRunner.recover(store, now = 2_000 + TaskRunner.STALE_LEASE))
        assertEquals(Outcome.COMPLETED, TaskRunner.advance(store, again, "w", present, exec(searchOk)))
    }

    @Test fun approvingOneOperationNeverApprovesTheRestOfTheTask() = runBlocking {
        val id = queued("dial", "save_to_file")
        assertEquals(Outcome.WAITING_APPROVAL, TaskRunner.advance(store, id, "w", present, exec()))
        TaskRunner.approve(store, id, 5)
        assertNull(store.get(id)!!.approvedAt)                                   // only the call was approved
        assertEquals(Outcome.STEP_DONE, TaskRunner.advance(store, id, "w", present, exec(true to """{"ok":true}""")))
        assertEquals(Outcome.WAITING_APPROVAL, TaskRunner.advance(store, id, "w", present, exec()))   // the save asks on its own
        assertEquals(1, calls.size)
    }

    @Test fun persistedApprovalAfterClockRollbackNeverReachesTheExecutorUntilReapproved() = runBlocking {
        val id = queued("dial")
        assertEquals(Outcome.WAITING_APPROVAL, TaskRunner.advance(store, id, "w", present, exec()))
        assertTrue(TaskRunner.approve(store, id, present.now))
        val rolledBack = present.copy(now = present.now - 1)
        assertEquals(Outcome.WAITING_APPROVAL, TaskRunner.advance(store, id, "w", rolledBack, exec()))
        assertEquals(State.WAITING_FOR_APPROVAL, store.get(id)!!.state)
        assertTrue(calls.isEmpty())
        assertEquals(Outcome.NOTHING, TaskRunner.advance(store, id, "w", present, exec()))
        assertTrue(calls.isEmpty())
        assertTrue(TaskRunner.approve(store, id, rolledBack.now))
        TaskRunner.advance(store, id, "w", rolledBack, exec(true to """{"ok":true}"""))
        assertEquals(listOf("dial"), calls)
    }

    @Test fun aStepHeldBySomeoneElseCannotBeFinishedByThisWorker() = runBlocking {
        val id = queued("web_search")
        val stolen: StepExecutor = { _, _ -> store.apply(id, TaskMachine.Event.LEASE_LOST) { it.copy(lease = "other") }; searchOk }
        assertEquals(Outcome.NOTHING, TaskRunner.advance(store, id, "w", present, stolen))
        assertEquals(0, store.get(id)!!.next)                                    // not marked done by the wrong holder
    }

    @Test fun aTaskPausedDuringItsFinalCheckFinishesAfterResume() = runBlocking {
        val id = queued("web_search")
        store.apply(id, TaskMachine.Event.START) { it.copy(lease = "w") }
        store.apply(id, TaskMachine.Event.ALL_DONE) { it.copy(next = 1, steps = it.steps.map { s -> s.copy(state = ExecutionStore.StepState.DONE, verified = true) }) }
        store.apply(id, TaskMachine.Event.PAUSE); store.apply(id, TaskMachine.Event.RESUME)
        assertEquals(Outcome.COMPLETED, TaskRunner.advance(store, id, "w", present, exec()))
    }

    // ---- EAGLE-AUD-002: a step that changes something is never repeated on its own when its outcome is uncertain ----

    @Test fun pausingAnInFlightEffectSurvivesReloadWithoutReplay() = runBlocking {
        val id = queued("dial")
        assertEquals(Outcome.WAITING_APPROVAL, TaskRunner.advance(store, id, "w", present, exec()))
        assertTrue(TaskRunner.approve(store, id, 1_000))
        val inFlight: StepExecutor = { tool, _ ->
            calls += tool
            val paused = store.apply(id, TaskMachine.Event.PAUSE, "owner paused live step")
            assertEquals(State.OUTCOME_UNKNOWN, paused?.state)
            true to """{"ok":true}""" // A late return cannot overwrite the owner's durable pause.
        }
        assertEquals(Outcome.NOTHING, TaskRunner.advance(store, id, "w", present, inFlight))
        val reopened = ExecutionStore(File(tmp.root, "tasks.json")) { clock }
        val held = reopened.get(id)!!
        assertEquals(State.OUTCOME_UNKNOWN, held.state)
        assertEquals(ExecutionStore.StepState.OUTCOME_UNKNOWN, held.current!!.state)
        assertNull(held.lease)
        assertNull(held.current!!.approvedAt)
        assertTrue(held.report.contains("⚠"))
        assertNull(reopened.apply(id, TaskMachine.Event.RESUME))
        assertEquals(Outcome.NOTHING, TaskRunner.advance(reopened, id, "w2", present, exec()))
        assertEquals(listOf("dial"), calls)
        assertTrue(TaskRunner.resolveUnknown(reopened, reopened.get(id)!!, happened = false))
        assertEquals(Outcome.WAITING_APPROVAL, TaskRunner.advance(reopened, id, "w2", present, exec()))
        assertEquals(listOf("dial"), calls)
    }

    @Test fun aLegacyPauseWithAnUnsettledOperationCannotResumeDirectly() = runBlocking {
        val id = queued("save_to_file")
        assertEquals(Outcome.WAITING_APPROVAL, TaskRunner.advance(store, id, "w", present, exec()))
        assertTrue(TaskRunner.approve(store, id, 1_000))
        store.apply(id, TaskMachine.Event.START) { t ->
            t.copy(lease = "old-worker", steps = t.steps.map { it.copy(state = ExecutionStore.StepState.RUNNING) })
        }
        val file = File(tmp.root, "tasks.json")
        val rows = org.json.JSONArray(SecureJson.text(file)!!)
        rows.getJSONObject(0).put("state", State.PAUSED.name)
        SecureJson.write(file, rows.toString()) // persisted by an older UI, after its unguarded Pause
        val reopened = ExecutionStore(file) { clock }
        assertEquals(State.OUTCOME_UNKNOWN, reopened.apply(id, TaskMachine.Event.RESUME)?.state)
        val t = reopened.get(id)!!
        assertNull(t.approvedAt); assertTrue(t.approvedPlan.isEmpty())
        assertEquals(Outcome.NOTHING, TaskRunner.advance(reopened, id, "new-worker", present, exec()))
        assertTrue(calls.isEmpty())
    }

    @Test fun theAppKilledRightAfterAnOperationStartedNeverRepeatsIt() = runBlocking {
        val id = queued("dial")
        assertEquals(Outcome.WAITING_APPROVAL, TaskRunner.advance(store, id, "w", present, exec())); TaskRunner.approve(store, id, 1_000)
        store.apply(id, TaskMachine.Event.START) { it.copy(lease = "dead", leaseAt = 0, steps = it.steps.map { s -> s.copy(state = ExecutionStore.StepState.RUNNING) }) }
        assertEquals(1, TaskRunner.recover(store, now = TaskRunner.STALE_LEASE + 1))
        assertEquals(State.OUTCOME_UNKNOWN, store.get(id)!!.state)
        assertEquals(Outcome.NOTHING, TaskRunner.advance(store, id, "w", present, exec(true to "{}")))
        assertTrue(calls.isEmpty())                                                       // not called again
        assertTrue(store.get(id)!!.report.contains("⚠"))
    }

    @Test fun anOperationCutOffMidWayIsMarkedUnknownAndHeDecides() = runBlocking {
        val id = queued("dial", "save_to_file")
        TaskRunner.advance(store, id, "w", present, exec()); TaskRunner.approve(store, id, 1_000)
        val killed: StepExecutor = { _, _ -> calls += "dial"; throw kotlinx.coroutines.CancellationException("app closed") }
        assertTrue(runCatching { TaskRunner.advance(store, id, "w", present, killed) }.exceptionOrNull() is kotlinx.coroutines.CancellationException)
        assertEquals(State.OUTCOME_UNKNOWN, store.get(id)!!.state)
        assertTrue(TaskRunner.resolveUnknown(store, store.get(id)!!, happened = true))                 // he checked: the call happened
        assertEquals(1, store.get(id)!!.next)
        assertEquals(ExecutionStore.StepState.EXECUTED, store.get(id)!!.steps[0].state)
    }

    @Test fun aTimeoutOnAnOperationIsNotRetriedOnItsOwnAndARetryNeedsApprovalAgain() = runBlocking {
        val id = queued("dial")
        TaskRunner.advance(store, id, "w", present, exec()); TaskRunner.approve(store, id, 1_000)
        assertEquals(Outcome.UNKNOWN, TaskRunner.advance(store, id, "w", present, exec(false to "SocketTimeoutException: timeout")))
        assertTrue(TaskRunner.resolveUnknown(store, store.get(id)!!, happened = false))
        assertEquals(Outcome.WAITING_APPROVAL, TaskRunner.advance(store, id, "w", present, exec()))   // approval was cleared
        assertEquals(1, calls.size)
    }

    @Test fun aReadingStepInterruptedIsSimplyTakenAgain() = runBlocking {
        val id = queued("web_search")
        val killed: StepExecutor = { _, _ -> throw kotlinx.coroutines.CancellationException("closed") }
        runCatching { TaskRunner.advance(store, id, "w", present, killed) }
        assertEquals(State.QUEUED, store.get(id)!!.state)
        assertEquals(Outcome.COMPLETED, TaskRunner.advance(store, id, "w", present, exec(searchOk)))
    }

    // ---- EAGLE-AUD-004: an answer is not proof ----

    @Test fun anOperationWithoutProofIsReportedUnverifiedNeverVerified() = runBlocking {
        val id = queued("dial")
        TaskRunner.advance(store, id, "w", present, exec()); TaskRunner.approve(store, id, 1_000)
        assertEquals(Outcome.COMPLETED, TaskRunner.advance(store, id, "w", present, exec(true to """{"ok":true}""")))
        val t = store.get(id)!!
        assertEquals(ExecutionStore.StepState.EXECUTED, t.steps[0].state); assertNull(t.steps[0].verified)
        assertFalse(StepVerifier.allVerified(t)); assertTrue(t.report.contains("دون تحقق مستقل"))
    }

    /** Re-audit R-T5-04: a partial step stays PARTIAL in the store and report, and the task does not complete. */
    @Test fun aPartialStepIsKeptAsPartial() = runBlocking {
        val id = photoQueued(3)
        assertEquals(Outcome.WAITING_APPROVAL, TaskRunner.advance(store, id, "w", present, exec()))
        assertTrue(TaskRunner.approve(store, id, now = 5))
        val out = TaskRunner.advance(store, id, "w", present, exec(true to PhotoMoveReceipt.Batch(3, 1, 0, 2).json("Trip", (1L..3L).toList())))
        val t = store.get(id)!!
        assertEquals(ExecutionStore.StepState.PARTIAL, t.steps[0].state); assertEquals(false, t.steps[0].verified)
        assertEquals(Outcome.FAILED, out); assertTrue(StepVerifier.report(t).contains("◐ 1."))
    }

    /** PR #8 A-05: after a partial step nothing further runs. */
    @Test fun nothingRunsAfterAPartialStep() = runBlocking {
        val id = photoQueued(5, "web_search")
        assertEquals(Outcome.WAITING_APPROVAL, TaskRunner.advance(store, id, "w", present, exec()))
        assertTrue(TaskRunner.approve(store, id, now = 5))
        assertEquals(Outcome.FAILED, TaskRunner.advance(store, id, "w", present, exec(true to PhotoMoveReceipt.Batch(5, 2, 0, 3).json("Trip", (1L..5L).toList()))))
        assertEquals(ExecutionStore.StepState.PARTIAL, store.get(id)!!.steps[0].state)
        assertEquals(Outcome.NOTHING, TaskRunner.advance(store, id, "w", present, exec(searchOk)))
        assertEquals(ExecutionStore.StepState.PENDING, store.get(id)!!.steps[1].state)
    }

    @Test fun anOldPhotoMoveReceiptCannotAdvanceOrReplayAWrite() = runBlocking {
        val id = queued("photos_move", "web_search")
        assertEquals(Outcome.WAITING_APPROVAL, TaskRunner.advance(store, id, "w", present, exec()))
        assertTrue(TaskRunner.approve(store, id, now = 5))
        val result = """{"moved":2,"requested":5,"album":"Trip"}"""
        assertEquals(Outcome.UNKNOWN, TaskRunner.advance(store, id, "w", present, exec(true to result)))
        val task = store.get(id)!!
        assertEquals(ExecutionStore.StepState.OUTCOME_UNKNOWN, task.steps[0].state)
        assertNull(task.steps[0].verified)
        assertNull(task.steps[0].approvedAt)
        assertNull(task.approvedAt)
        assertEquals("", task.approvedPlan)
        assertEquals(ExecutionStore.StepState.PENDING, task.steps[1].state)
        assertEquals(Outcome.NOTHING, TaskRunner.advance(store, id, "w", present, exec(searchOk)))
        assertEquals(1, store.get(id)!!.steps[0].attempts)
        assertTrue(TaskRunner.resolveUnknown(store, store.get(id)!!, happened = false))
        assertEquals(Outcome.WAITING_APPROVAL, TaskRunner.advance(store, id, "w", present, exec()))
        assertEquals(listOf("photos_move"), calls)
    }
    @Test fun staleApprovalAndRejectionDoNotAuthorizeTheChangedStoredOperation() = runBlocking {
        val id = queued("save_to_file")
        assertEquals(Outcome.WAITING_APPROVAL, TaskRunner.advance(store, id, "w", present, exec()))
        val displayed = store.get(id)!!
        store.note(id, "different arguments") { task ->
            task.copy(steps = task.steps.map { it.copy(args = """{"filename":"changed.txt","content":"Test content"}""") })
        }
        assertFalse(TaskRunner.approve(store, id, 5, shown = displayed))
        assertFalse(TaskRunner.denyShown(store, displayed))
        val updated = store.get(id)!!
        assertEquals(State.WAITING_FOR_APPROVAL, updated.state)
        assertNull(updated.approvedAt)
        assertTrue(calls.isEmpty())
        assertTrue(TaskRunner.approve(store, id, 6, shown = updated))
        assertEquals(Outcome.COMPLETED, TaskRunner.advance(store, id, "w", present, exec(saved("changed.txt"))))
    }
    @Test fun corruptOrMissingCurrentStoreNeverRestoresAnOlderApprovedOperation() = runBlocking {
        val id = queued("save_to_file")
        assertEquals(Outcome.WAITING_APPROVAL, TaskRunner.advance(store, id, "w", present, exec()))
        assertTrue(TaskRunner.approve(store, id, 1_000))
        val current = File(tmp.root, "tasks.json")
        val stale = current.readBytes()
        assertEquals(Outcome.COMPLETED, TaskRunner.advance(store, id, "w", present, exec(savedOk)))
        val previous = File(current.path + ".prev").apply { writeBytes(stale) }
        suspend fun assertNoReplay() {
            val r = runCatching { TaskRunner.advance(store, id, "w", present, exec(savedOk)) }
            assertTrue(r.exceptionOrNull() is SecureJson.Damaged)
            assertTrue(runCatching { store.create("new", "o", listOf(step("save_to_file"))) }
                .exceptionOrNull() is SecureJson.Damaged)
            assertEquals(listOf("save_to_file"), calls)
            assertArrayEquals(stale, previous.readBytes())
        }
        val corrupt = "{truncated"
        current.writeText(corrupt)
        assertNoReplay()
        assertEquals(corrupt, current.readText())
        assertTrue(current.delete())
        assertNoReplay()
        assertFalse(current.exists())
    }
    @Test fun aStaleUncertainCardCanNeitherAdvanceNorRetryAnUpdatedEffect() = runBlocking {
        val id = queued("dial")
        assertEquals(Outcome.WAITING_APPROVAL, TaskRunner.advance(store, id, "w", present, exec()))
        assertTrue(TaskRunner.approve(store, id, now = 5))
        assertEquals(Outcome.UNKNOWN, TaskRunner.advance(store, id, "w", present, exec(false to "TOOL_FAILED:IO: interrupted")))
        val shown = store.get(id)!!
        store.note(id, "different outcome evidence") { it.copy(report = "New evidence to review") }
        val current = store.get(id)!!
        assertFalse(TaskRunner.resolveUnknown(store, shown, happened = true))
        assertFalse(TaskRunner.resolveUnknown(store, shown, happened = false))
        assertEquals(current, store.get(id))
        assertTrue(TaskRunner.resolveUnknown(store, current, happened = false))
        assertEquals(Outcome.WAITING_APPROVAL, TaskRunner.advance(store, id, "w", present, exec()))
        assertEquals(listOf("dial"), calls)
    }

    @Test fun anOldCompletionReportCannotAuthorizeDependentWork() = runBlocking {
        val id = queued("dial")
        assertEquals(Outcome.WAITING_APPROVAL, TaskRunner.advance(store, id, "w", present, exec()))
        assertTrue(TaskRunner.approve(store, id, now = 5))
        assertEquals(Outcome.COMPLETED, TaskRunner.advance(store, id, "w", present, exec(true to """{"opened":"dial"}""")))
        val shown = store.get(id)!!
        store.note(id, "updated report") { it.copy(report = "New report") }
        val current = store.get(id)!!
        assertFalse(TaskRunner.confirmShownResult(store, shown))
        assertFalse(store.get(id)!!.resultConfirmed)
        assertTrue(TaskRunner.confirmShownResult(store, current))
        assertTrue(store.get(id)!!.resultConfirmed)
        assertFalse(TaskRunner.confirmShownResult(store, current))
    }
    @Test fun aLegacyRunningTaskWithoutALeaseIsHeldInsteadOfIgnored() {
        val id = queued("dial")
        assertNotNull(store.apply(id, TaskMachine.Event.START) { t ->
            t.copy(steps = t.steps.map { it.copy(state = ExecutionStore.StepState.RUNNING) })
        })
        assertEquals(1, TaskRunner.recover(store, TaskRunner.STALE_LEASE + 1))
        assertEquals(State.OUTCOME_UNKNOWN, store.get(id)!!.state)
        assertEquals(ExecutionStore.StepState.OUTCOME_UNKNOWN, store.get(id)!!.current!!.state)
        assertTrue(calls.isEmpty())
    }
    @Test fun aLateReplyCannotSettleANewerAttemptUsingTheSameWorkerName() = runBlocking {
        val id = queued("dial")
        val oldReply = CompletableDeferred<Unit>()
        val newReply = CompletableDeferred<Unit>()
        assertEquals(Outcome.WAITING_APPROVAL, TaskRunner.advance(store, id, "panel", present, exec()))
        assertTrue(TaskRunner.approve(store, id, now = 5))
        val old = async(start = CoroutineStart.UNDISPATCHED) {
            TaskRunner.advance(store, id, "panel", present) { _, _ -> kotlinx.coroutines.withTimeout(5_000) { oldReply.await() }; true to """{"opened":"old"}""" }
        }
        assertEquals(State.OUTCOME_UNKNOWN, store.apply(id, TaskMachine.Event.PAUSE)?.state)
        assertTrue(TaskRunner.resolveUnknown(store, store.get(id)!!, happened = false))
        assertEquals(Outcome.WAITING_APPROVAL, TaskRunner.advance(store, id, "panel", present, exec()))
        assertTrue(TaskRunner.approve(store, id, now = 5))
        val fresh = async(start = CoroutineStart.UNDISPATCHED) {
            TaskRunner.advance(store, id, "panel", present) { _, _ -> kotlinx.coroutines.withTimeout(5_000) { newReply.await() }; true to """{"opened":"new"}""" }
        }
        try {
            assertEquals(2, store.get(id)!!.current!!.attempts)
            oldReply.complete(Unit)
            assertEquals(Outcome.NOTHING, old.await())
            assertEquals(State.RUNNING, store.get(id)!!.state)
            newReply.complete(Unit)
            assertEquals(Outcome.COMPLETED, fresh.await())
            assertTrue(store.get(id)!!.steps.single().output.contains("new"))
        } finally {
            oldReply.complete(Unit)
            newReply.complete(Unit)
        }
    }

    @Test fun restoringAnOlderApprovedTaskSnapshotDoesNotReplayTheEffect() = runBlocking {
        val id = queued("save_to_file")
        assertEquals(Outcome.WAITING_APPROVAL, TaskRunner.advance(store, id, "panel", present, exec()))
        assertTrue(TaskRunner.approve(store, id, clock))
        val file = File(tmp.root, "tasks.json")
        val older = file.readBytes()
        assertEquals(Outcome.COMPLETED, TaskRunner.advance(store, id, "panel", present, exec(saved("a.txt"))))
        file.writeBytes(older) // synthetic rollback of the task file only
        val reopened = ExecutionStore(file) { clock }
        assertEquals(Outcome.UNKNOWN, TaskRunner.advance(reopened, id, "panel", present, exec(saved("a.txt"))))
        assertEquals(listOf("save_to_file"), calls)
        val held = reopened.get(id)!!
        assertEquals(State.OUTCOME_UNKNOWN, held.state)
        assertTrue(TaskRunner.resolveUnknown(reopened, held, happened = false))
        assertEquals(Outcome.WAITING_APPROVAL, TaskRunner.advance(reopened, id, "panel", present, exec()))
        assertTrue(TaskRunner.approve(reopened, id, clock))
        assertEquals(Outcome.COMPLETED, TaskRunner.advance(reopened, id, "panel", present, exec(saved("a.txt"))))
        assertEquals(listOf("save_to_file", "save_to_file"), calls)
    }

    @Test fun aCorruptDispatchRecordCannotPermitAConsequentialStep() = runBlocking {
        val id = queued("save_to_file")
        assertEquals(Outcome.WAITING_APPROVAL, TaskRunner.advance(store, id, "panel", present, exec()))
        assertTrue(TaskRunner.approve(store, id, clock))
        val ledger = File(tmp.root, "tasks.json.dispatch")
        ledger.writeText("invalid dispatch record")
        assertEquals(Outcome.UNKNOWN, TaskRunner.advance(store, id, "panel", present, exec(saved("a.txt"))))
        assertTrue(calls.isEmpty())
        assertEquals("invalid dispatch record", ledger.readText())
    }

    @Test fun aStopObservedAfterSavingTheDispatchRecordStillBlocksTheExecutor() = runBlocking {
        val id = queued("save_to_file")
        assertEquals(Outcome.WAITING_APPROVAL, TaskRunner.advance(store, id, "panel", present, exec()))
        assertTrue(TaskRunner.approve(store, id, clock))
        var reads = 0
        val stopping = present.copy(stopNow = { ++reads >= 3 })
        assertEquals(Outcome.UNKNOWN, TaskRunner.advance(store, id, "panel", stopping, exec(saved("a.txt"))))
        assertTrue("a late stop cannot enter the fixture executor", calls.isEmpty())
        assertTrue("the stop was checked after the local dispatch record", File(tmp.root, "tasks.json.dispatch").exists())
        assertEquals(State.OUTCOME_UNKNOWN, store.get(id)!!.state)
    }
}
