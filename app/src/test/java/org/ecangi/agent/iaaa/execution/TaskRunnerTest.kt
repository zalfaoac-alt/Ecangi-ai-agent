package org.ecangi.agent.iaaa.execution

import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.execution.TaskMachine.State
import org.ecangi.agent.iaaa.execution.TaskRunner.Outcome
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class TaskRunnerTest {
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
    private fun step(tool: String): ExecutionStore.Step {
        val (args, check) = when (tool) {
            "web_search" -> "{}" to StepCheckPolicy.SEARCH
            "arithmetic" -> """{"operation":"add","a":40,"b":2}""" to StepCheckPolicy.ARITHMETIC
            "save_to_file" -> """{"filename":"a.txt","content":"hello"}""" to StepCheckPolicy.SAVE
            else -> "{}" to "review the result manually"
        }
        return ExecutionStore.Step("id-$tool", "do $tool", tool, args, check)
    }
    private fun queued(vararg tools: String): String {
        val t = store.create("goal", "owner words", tools.map(::step))
        store.apply(t.id, TaskMachine.Event.QUEUE); return t.id
    }
    /** Approves exactly the step currently shown (id and argument hash), as the approval prompt does. */
    private fun approveShown(id: String, now: Long): Boolean =
        store.get(id)!!.current!!.let { TaskRunner.approve(store, id, now, it.id, ExecutionPolicy.stepHash(it)) }
    private val searchOk = true to """{"results":[{"url":"https://a.b"}]}"""
    private val savedOk = true to """{"saved":true,"filename":"a.txt","bytes":5,"readBack":true,"content_verified":true,"verification":"content","sha256":"2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824"}"""

    @Test fun readingStepsRunAloneAndTheTaskIsVerifiedAtTheEnd() = runBlocking {
        val id = queued("web_search", "arithmetic")
        assertEquals(Outcome.STEP_DONE, TaskRunner.advance(store, id, "w", away, exec(searchOk)))
        assertEquals(Outcome.COMPLETED, TaskRunner.advance(store, id, "w", away, exec(true to """{"result":42}""")))
        val t = store.get(id)!!
        assertEquals(State.COMPLETED, t.state); assertTrue(t.report.contains("✓ 2."))
        assertEquals(listOf("PLAN_READY", "QUEUE", "START", "STEP_DONE", "START", "ALL_DONE", "VERIFIED"), t.audit.map { it.event })
    }

    @Test fun savingRunsWithoutAConfirmationButton() = runBlocking {
        val id = queued("save_to_file", "save_to_file")
        assertEquals(Outcome.STEP_DONE, TaskRunner.advance(store, id, "w", present, exec(savedOk)))
        assertEquals(Outcome.COMPLETED, TaskRunner.advance(store, id, "w", present, exec(savedOk)))
        assertEquals(2, calls.size)
    }

    @Test fun anOutwardStepNeedsItsOwnApprovalAndHisPresence() = runBlocking {
        val id = queued("dial")
        approveShown(id, 0).let { assertFalse(it) }                 // nothing to approve yet
        assertEquals(Outcome.WAITING_APPROVAL, TaskRunner.advance(store, id, "w", present, exec()))
        approveShown(id, 5)
        assertEquals(Outcome.WAITING_APPROVAL, TaskRunner.advance(store, id, "w", away, exec()))    // approved, but nobody is watching
        assertTrue(calls.isEmpty())
        approveShown(id, 6)
        assertEquals(Outcome.AWAITING_CONFIRMATION, TaskRunner.advance(store, id, "w", present, exec(true to """{"ok":true}""")))
    }

    /** Corrective register R03: an approval for a step other than the one now waiting is refused. */
    @Test fun aStaleApprovalCannotApproveAnotherStep() = runBlocking {
        val id = queued("dial")
        assertEquals(Outcome.WAITING_APPROVAL, TaskRunner.advance(store, id, "w", present, exec()))
        val shown = store.get(id)!!.current!!
        assertFalse(TaskRunner.approve(store, id, 5, "some-other-step", ExecutionPolicy.stepHash(shown)))
        assertFalse(TaskRunner.approve(store, id, 5, shown.id, "hash-of-something-else"))
        assertNull(store.get(id)!!.current!!.approvedAt)
        assertTrue(TaskRunner.approve(store, id, 6, shown.id, ExecutionPolicy.stepHash(shown)))
    }

    /** Corrective register R01: two runners (worker and open app) racing on one step execute it exactly once. */
    @Test fun twoRunnersNeverExecuteTheSameStepTwice() = runBlocking {
        val id = queued("web_search")
        val executed = java.util.concurrent.atomic.AtomicInteger(0)
        val slow: StepExecutor = { _, _ -> executed.incrementAndGet(); kotlinx.coroutines.delay(200); searchOk }
        val a = async(kotlinx.coroutines.Dispatchers.Default) { TaskRunner.advance(store, id, "worker", present, slow) }
        val b = async(kotlinx.coroutines.Dispatchers.Default) { TaskRunner.advance(store, id, "attended", present, slow) }
        a.await(); b.await()
        assertEquals(1, executed.get())
    }

    @Test fun pauseAndResumeCannotReleaseAnActiveWriteLease() = runBlocking {
        val id = queued("save_to_file")
        val started = kotlinx.coroutines.CompletableDeferred<Unit>()
        val finish = kotlinx.coroutines.CompletableDeferred<Unit>()
        val first = async {
            TaskRunner.advance(store, id, "first", present) { _, _ ->
                started.complete(Unit)
                finish.await()
                savedOk
            }
        }
        started.await()
        try {
            assertNull(store.apply(id, TaskMachine.Event.PAUSE))
            assertNull(store.apply(id, TaskMachine.Event.RESUME))
            assertEquals("first", store.get(id)!!.lease)
            assertEquals(Outcome.NOTHING, TaskRunner.advance(store, id, "second", present, exec()))
        } finally {
            finish.complete(Unit)
        }
        assertEquals(Outcome.COMPLETED, first.await())
    }

    @Test fun singleTaskCancelInterruptsActiveStepWithoutCompletingIt() = runBlocking {
        val id = queued("save_to_file")
        val started = kotlinx.coroutines.CompletableDeferred<Unit>()
        val cleanup = kotlinx.coroutines.CompletableDeferred<Unit>()
        val operation = async {
            TaskRunner.advance(store, id, "writer", present) { _, _ ->
                started.complete(Unit)
                try { kotlinx.coroutines.awaitCancellation() } finally { cleanup.complete(Unit) }
            }
        }
        started.await()
        try {
            assertTrue(TaskRunner.cancel(store, id))
            kotlinx.coroutines.withTimeout(1000) { cleanup.await() }
            assertEquals(Outcome.UNKNOWN, operation.await())
            val reopened = ExecutionStore(File(tmp.root, "tasks.json"))
            val saved = reopened.get(id)!!
            assertEquals(State.OUTCOME_UNKNOWN, saved.state)
            assertTrue(saved.cancelAfterReconciliation)
            assertEquals(ExecutionStore.StepState.OUTCOME_UNKNOWN, saved.current!!.state)
            assertEquals(0, saved.next)
            assertTrue(TaskRunner.resolveUnknown(reopened, id, happened = false, shown = saved.current!!))
            assertEquals(State.CANCELLED, reopened.get(id)!!.state)
            assertEquals(Outcome.NOTHING, TaskRunner.advance(reopened, id, "another", present, exec()))
        } finally { operation.cancel() }
    }

    @Test fun pausingAWriteKeepsTheEffectUnknownUntilTheExactAttemptIsReconciled() = runBlocking {
        val id = queued("save_to_file", "arithmetic")
        val checkpoint = kotlinx.coroutines.CompletableDeferred<Unit>()
        val written = File(tmp.root, "applied-only-once.txt")
        val operation = async {
            TaskRunner.advance(store, id, "writer", present) { _, _ ->
                written.writeText("synthetic side effect")
                checkpoint.complete(Unit)
                kotlinx.coroutines.awaitCancellation()
            }
        }
        try {
            kotlinx.coroutines.withTimeout(2_000) { checkpoint.await() }
            assertTrue(TaskRunner.pause(store, id))
            val reopened = ExecutionStore(File(tmp.root, "tasks.json"))
            val paused = reopened.get(id)!!
            assertEquals(State.OUTCOME_UNKNOWN, paused.state)
            assertFalse(paused.cancelAfterReconciliation)
            assertNull(reopened.apply(id, TaskMachine.Event.RESUME))
            val shown = paused.current!!
            assertEquals(Outcome.UNKNOWN, kotlinx.coroutines.withTimeout(2_000) { operation.await() })
            assertFalse(TaskRunner.resolveUnknown(reopened, id, true, shown.copy(attempts = shown.attempts - 1)))
            assertFalse(TaskRunner.resolveUnknown(reopened, id, true, shown.copy(args = """{"changed":true}""")))
            assertTrue(TaskRunner.resolveUnknown(reopened, id, true, shown))
            assertEquals(1, reopened.get(id)!!.next)
            assertEquals("synthetic side effect", written.readText())
            assertEquals(Outcome.AWAITING_CONFIRMATION, TaskRunner.advance(reopened, id, "reader", present,
                exec(true to """{"result":42}""")))
            assertEquals(listOf("arithmetic"), calls)
        } finally {
            operation.cancel()
        }
    }

    @Test fun globalStopInterruptsAnActiveWriteAndForbidsBlindReplay() = runBlocking {
        val policy = org.ecangi.agent.iaaa.screen.ScreenPolicy
        policy.resume(byOwner = true)
        val id = queued("save_to_file")
        val started = kotlinx.coroutines.CompletableDeferred<Unit>()
        val operation = async {
            TaskRunner.advanceUntilStop(store, id, "writer", present) { _, _ ->
                started.complete(Unit)
                kotlinx.coroutines.awaitCancellation()
            }
        }
        try {
            started.await()
            policy.stopAll(byOwner = true)
            assertEquals(Outcome.UNKNOWN, kotlinx.coroutines.withTimeout(1000) { operation.await() })
            assertEquals(State.OUTCOME_UNKNOWN, store.get(id)!!.state)
            assertNull(store.apply(id, TaskMachine.Event.RESUME))
        } finally {
            operation.cancel()
            policy.resume(byOwner = true)
        }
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
        // A write that answers without proof may already have acted: it is uncertain (he checks), never simply failed or repeated.
        assertEquals(Outcome.UNKNOWN, TaskRunner.advance(store, id, "w", present, exec(true to "I saved it, trust me")))
        val again = queued("web_search")
        store.apply(again, TaskMachine.Event.START) { it.copy(lease = "dead-worker") }
        assertEquals(0, TaskRunner.recover(store, now = 2_000))                  // a fresh lease may still be alive
        assertEquals(1, TaskRunner.recover(store, now = 2_000 + TaskRunner.STALE_LEASE))
        assertEquals(Outcome.COMPLETED, TaskRunner.advance(store, again, "w", present, exec(searchOk)))
    }

    @Test fun approvingOneOperationNeverApprovesTheRestOfTheTask() = runBlocking {
        val id = queued("dial", "compose_message")
        assertEquals(Outcome.WAITING_APPROVAL, TaskRunner.advance(store, id, "w", present, exec()))
        approveShown(id, 5)
        assertNull(store.get(id)!!.approvedAt)                                   // only the call was approved
        // A simulated call timing out may already have happened. Continuing requires separate owner reconciliation,
        // which must not count as approving the next operation.
        assertEquals(Outcome.UNKNOWN, TaskRunner.advance(store, id, "w", present, exec(false to "SocketTimeoutException: timeout")))
        assertTrue(TaskRunner.resolveUnknown(store, id, happened = true, shown = store.get(id)!!.current!!))
        assertEquals(Outcome.WAITING_APPROVAL, TaskRunner.advance(store, id, "w", present, exec()))   // the message asks on its own
        assertEquals(1, calls.size)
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
        store.apply(id, TaskMachine.Event.ALL_DONE) { it.copy(next = 1, steps = it.steps.map { s -> s.copy(state = ExecutionStore.StepState.DONE, verified = true, output = searchOk.second) }) }
        store.apply(id, TaskMachine.Event.PAUSE); store.apply(id, TaskMachine.Event.RESUME)
        assertEquals(Outcome.COMPLETED, TaskRunner.advance(store, id, "w", present, exec()))
    }

    // ---- EAGLE-AUD-002: a step that changes something is never repeated on its own when its outcome is uncertain ----

    @Test fun theAppKilledRightAfterAnOperationStartedNeverRepeatsIt() = runBlocking {
        val id = queued("dial")
        assertEquals(Outcome.WAITING_APPROVAL, TaskRunner.advance(store, id, "w", present, exec())); approveShown(id, 1_000)
        store.apply(id, TaskMachine.Event.START) { it.copy(lease = "dead", leaseAt = 0, steps = it.steps.map { s -> s.copy(state = ExecutionStore.StepState.RUNNING) }) }
        assertEquals(1, TaskRunner.recover(store, now = TaskRunner.STALE_LEASE + 1))
        assertEquals(State.OUTCOME_UNKNOWN, store.get(id)!!.state)
        assertEquals(Outcome.NOTHING, TaskRunner.advance(store, id, "w", present, exec(true to "{}")))
        assertTrue(calls.isEmpty())                                                       // not called again
        assertTrue(store.get(id)!!.report.contains("⚠"))
    }

    @Test fun anOperationCutOffMidWayIsMarkedUnknownAndHeDecides() = runBlocking {
        val id = queued("dial", "save_to_file")
        TaskRunner.advance(store, id, "w", present, exec()); approveShown(id, 1_000)
        val killed: StepExecutor = { _, _ -> calls += "dial"; throw kotlinx.coroutines.CancellationException("app closed") }
        assertTrue(runCatching { TaskRunner.advance(store, id, "w", present, killed) }.exceptionOrNull() is kotlinx.coroutines.CancellationException)
        assertEquals(State.OUTCOME_UNKNOWN, store.get(id)!!.state)
        assertTrue(TaskRunner.resolveUnknown(store, id, happened = true, shown = store.get(id)!!.current!!))                 // he checked: the call happened
        assertEquals(1, store.get(id)!!.next)
        assertEquals(ExecutionStore.StepState.EXECUTED, store.get(id)!!.steps[0].state)
    }

    @Test fun aTimeoutOnAnOperationIsNotRetriedOnItsOwnAndARetryNeedsApprovalAgain() = runBlocking {
        val id = queued("dial")
        TaskRunner.advance(store, id, "w", present, exec()); approveShown(id, 1_000)
        assertEquals(Outcome.UNKNOWN, TaskRunner.advance(store, id, "w", present, exec(false to "SocketTimeoutException: timeout")))
        assertTrue(TaskRunner.resolveUnknown(store, id, happened = false, shown = store.get(id)!!.current!!))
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
        TaskRunner.advance(store, id, "w", present, exec()); approveShown(id, 1_000)
        assertEquals(Outcome.AWAITING_CONFIRMATION, TaskRunner.advance(store, id, "w", present, exec(true to """{"ok":true}""")))
        val t = store.get(id)!!
        assertEquals(State.AWAITING_CONFIRMATION, t.state)
        assertEquals(ExecutionStore.StepState.EXECUTED, t.steps[0].state); assertNull(t.steps[0].verified)
        assertFalse(StepVerifier.allVerified(t)); assertTrue(t.report.contains("دون تحقق مستقل"))
    }

    /** Re-audit R-T5-04: a partial step stays PARTIAL in the store and report, and the task does not complete. */
    @Test fun aPartialStepIsKeptAsPartial() = runBlocking {
        val id = queued("photos_move")
        val out = TaskRunner.advance(store, id, "w", present, exec(true to """{"moved":1,"requested":3,"album":"Trip"}"""))
        val t = store.get(id)!!
        assertEquals(ExecutionStore.StepState.PARTIAL, t.steps[0].state); assertEquals(false, t.steps[0].verified)
        assertEquals(Outcome.FAILED, out); assertTrue(StepVerifier.report(t).contains("◐ 1."))
    }

    /** PR #8 A-05: after a partial step nothing further runs. */
    @Test fun nothingRunsAfterAPartialStep() = runBlocking {
        val id = queued("photos_move", "web_search")
        assertEquals(Outcome.FAILED, TaskRunner.advance(store, id, "w", present, exec(true to """{"moved":2,"requested":5}""")))
        assertEquals(Outcome.NOTHING, TaskRunner.advance(store, id, "w", present, exec(searchOk)))
        assertEquals(ExecutionStore.StepState.PENDING, store.get(id)!!.steps[1].state)
    }

    /** Corrective B03: a result without proof is not complete until he accepts it. */
    @Test fun aResultWithoutProofWaitsForHimUntilHeAcceptsIt() = runBlocking {
        val id = queued("dial")
        TaskRunner.advance(store, id, "w", present, exec()); approveShown(id, 1_000)
        assertEquals(Outcome.AWAITING_CONFIRMATION, TaskRunner.advance(store, id, "w", present, exec(true to """{"ok":true}""")))
        assertEquals(State.AWAITING_CONFIRMATION, store.get(id)!!.state)
        assertTrue(TaskRunner.acceptResult(store, id))
        assertEquals(State.COMPLETED, store.get(id)!!.state)
    }

    /** Corrective R02: a step that needs him stops when he leaves in the middle of the task. */
    @Test fun aStepThatNeedsHimStopsWhenHeLeavesMidTask() = runBlocking {
        val id = queued("web_search", "save_to_file")
        assertEquals(Outcome.STEP_DONE, TaskRunner.advance(store, id, "w", present, exec(searchOk)))
        assertEquals(Outcome.WAITING_APPROVAL, TaskRunner.advance(store, id, "w", away, exec(savedOk)))
        assertEquals(listOf("web_search"), calls)
    }
}
