package org.ecangi.agent.iaaa.execution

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
    private fun step(tool: String) = ExecutionStore.Step("id-$tool", "do $tool", tool, "{}", "works")
    private fun queued(vararg tools: String): String {
        val t = store.create("goal", "owner words", tools.map(::step))
        store.apply(t.id, TaskMachine.Event.QUEUE); return t.id
    }
    private val searchOk = true to """{"results":[{"url":"https://a.b"}]}"""
    private val savedOk = true to """{"saved":true,"filename":"a.txt"}"""

    @Test fun readingStepsRunAloneAndTheTaskIsVerifiedAtTheEnd() = runBlocking {
        val id = queued("web_search", "arithmetic")
        assertEquals(Outcome.STEP_DONE, TaskRunner.advance(store, id, "w", away, exec(searchOk)))
        assertEquals(Outcome.COMPLETED, TaskRunner.advance(store, id, "w", away, exec(true to "42")))
        val t = store.get(id)!!
        assertEquals(State.COMPLETED, t.state); assertTrue(t.report.contains("✓ 2."))
        assertEquals(listOf("PLAN_READY", "QUEUE", "START", "STEP_DONE", "START", "ALL_DONE", "VERIFIED"), t.audit.map { it.event })
    }

    @Test fun aReversibleStepWaitsForOneApprovalPerTask() = runBlocking {
        val id = queued("save_to_file", "save_to_file")
        assertEquals(Outcome.WAITING_APPROVAL, TaskRunner.advance(store, id, "w", present, exec()))
        assertTrue(calls.isEmpty())                                              // nothing ran before his yes
        assertTrue(TaskRunner.approve(store, id, now = 5))
        assertEquals(Outcome.STEP_DONE, TaskRunner.advance(store, id, "w", present, exec(savedOk)))
        assertEquals(Outcome.COMPLETED, TaskRunner.advance(store, id, "w", present, exec(savedOk)))   // no second approval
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
}
