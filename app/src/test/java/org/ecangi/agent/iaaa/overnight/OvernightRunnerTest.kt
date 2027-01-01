package org.ecangi.agent.iaaa.overnight

import org.ecangi.agent.iaaa.BackgroundTaskStore
import org.ecangi.agent.iaaa.overnight.OvernightRunner.Action
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.Instant
import java.time.ZoneOffset

class OvernightRunnerTest {
    @get:Rule val temp = TemporaryFolder()

    private val source = "123e4567-e89b-12d3-a456-426614174000"
    private val tasks by lazy { BackgroundTaskStore(temp.newFolder("tasks")) }
    private val plan by lazy { OvernightStore(File(temp.root, "plan.json")) }
    private val runner by lazy { OvernightRunner(tasks, plan) }

    // Sunday: DeepSeek has no peak hours, so only the night window and the owner's switches decide.
    private fun input(now: String, stopped: Boolean = false, spend: Long? = 100L) =
        OvernightRunner.Inputs(Instant.parse(now), ZoneOffset.UTC, stopped, true, false, spend)

    private fun queued(vararg steps: String) = tasks.create(steps.toList()).also { plan.enqueue(it.id) }

    private fun proof(text: String) =
        BackgroundTaskStore.Verified(listOf(BackgroundTaskStore.Citation(text, text, source)), 0)

    private fun finishStep(id: String, lease: String) {
        val step = requireNotNull(tasks.begin(id, lease))
        assertTrue(tasks.complete(id, lease, step.id, proof("A verified synthetic finding for $id.")))
        plan.countStep()
    }

    @Test fun nothingQueuedMeansNothingToDo() {
        assertEquals(Action.Idle, runner.next(input("2026-12-20T01:00:00Z"), "w1"))
    }

    @Test fun beforeTheNightItWaits() {
        queued("Find open grants for rural agro-food businesses in Lebanon")
        assertEquals(Action.Wait(Instant.parse("2026-12-21T00:00:00Z"), OvernightPolicy.BEFORE_WINDOW),
            runner.next(input("2026-12-20T08:00:00Z"), "w1"))
        assertNull(plan.snapshot().night)
    }

    @Test fun theFirstStepOpensTheNightAndTheLastOneClosesIt() {
        val task = queued("step one", "step two")
        val first = runner.next(input("2026-12-20T01:00:00Z"), "w1")
        assertEquals(Action.RunStep(task.id, Instant.parse("2026-12-20T07:00:00Z")), first)
        assertEquals("w1", plan.snapshot().lease)
        finishStep(task.id, "w1")
        assertEquals(Action.RunStep(task.id, null), runner.next(input("2026-12-20T01:10:00Z"), "w2"))
        finishStep(task.id, "w2")
        val done = runner.next(input("2026-12-20T01:20:00Z", spend = 140L), "w3")
        assertEquals(Action.Finished(OvernightRunner.ALL_DONE, null, true), done)
        val last = requireNotNull(plan.snapshot().last)
        assertEquals(listOf(task.id), last.ids)
        assertEquals(2, last.steps)
        assertEquals(40L, last.spendMicros)
        assertTrue(plan.snapshot().queue.isEmpty())
    }

    @Test fun aStepCutShortIsReclaimedByTheNextRunNotLost() {
        val task = queued("only step")
        runner.next(input("2026-12-20T01:00:00Z"), "w1")
        assertNotNull(tasks.begin(task.id, "w1"))
        assertEquals(Action.RunStep(task.id, null), runner.next(input("2026-12-20T01:30:00Z"), "w2"))
        assertEquals(BackgroundTaskStore.State.QUEUED, tasks.get(task.id)?.state)
        assertEquals("w2", plan.snapshot().lease)
    }

    @Test fun aTaskRunningUnderAnotherLeaseIsNeverTaken() {
        val task = queued("only step")
        plan.setLease("w1")
        assertNotNull(tasks.begin(task.id, "someone-else"))
        val action = runner.next(input("2026-12-20T01:00:00Z"), "w2")
        assertEquals(OvernightRunner.NOTHING_RUNNABLE, (action as Action.Finished).reason)
        assertEquals("someone-else", tasks.get(task.id)?.lease)
    }

    @Test fun whenTheNightClosesUnfinishedWorkWaitsForTheNextNight() {
        val task = queued("step one", "step two")
        runner.next(input("2026-12-20T01:00:00Z"), "w1")
        finishStep(task.id, "w1")
        val closed = runner.next(input("2026-12-20T07:00:00Z"), "w2")
        val tomorrow = Instant.parse("2026-12-21T00:00:00Z")
        assertEquals(Action.Finished(OvernightPolicy.WINDOW_CLOSED, tomorrow, true), closed)
        assertEquals(listOf(task.id), plan.snapshot().queue)
        assertNull(plan.snapshot().night)
    }

    @Test fun stopEndsTheNightAndNothingIsRescheduled() {
        val task = queued("step one", "step two")
        runner.next(input("2026-12-20T01:00:00Z"), "w1")
        assertEquals(Action.Finished(OvernightPolicy.STOPPED, null, true),
            runner.next(input("2026-12-20T01:05:00Z", stopped = true), "w2"))
        assertEquals(BackgroundTaskStore.State.CANCELLED, tasks.get(task.id)?.state)
    }

    @Test fun stopDuringARunningStepCancelsItForGoodAndAQuickReEnableRevivesNothing() {
        val task = queued("step one", "step two")
        runner.next(input("2026-12-20T01:00:00Z"), "w1")
        val inFlight = requireNotNull(tasks.begin(task.id, "w1"))
        val stopped = runner.stop(input("2026-12-20T01:02:00Z", stopped = true), OvernightPolicy.STOPPED)
        assertEquals(Action.Finished(OvernightPolicy.STOPPED, null, true), stopped)
        assertEquals(BackgroundTaskStore.State.CANCELLED, tasks.get(task.id)?.state)
        assertFalse("a late checkpoint is refused", tasks.complete(task.id, "w1", inFlight.id, proof("late finding.")))
        // Re-enabled a second later: the cut-short step is not reclaimed and the request does not come back.
        assertEquals(Action.Idle, runner.next(input("2026-12-20T01:02:01Z"), "w2"))
        assertFalse(tasks.reclaimDeadLease(task.id, "w1"))
        assertTrue(plan.snapshot().queue.isEmpty())
        assertEquals(OvernightPolicy.STOPPED, plan.snapshot().last?.reason)
    }

    @Test fun stopBeforeTheNightCancelsWaitingWorkSoItNeverStartsLater() {
        val task = queued("only step")
        val stopped = runner.stop(input("2026-12-20T20:00:00Z", stopped = true), OvernightPolicy.STOPPED)
        assertEquals(Action.Finished(OvernightPolicy.STOPPED, null, false), stopped)
        assertEquals(BackgroundTaskStore.State.CANCELLED, tasks.get(task.id)?.state)
        assertEquals(Action.Idle, runner.next(input("2026-12-21T01:00:00Z"), "w1"))
    }

    @Test fun switchingOvernightOffCancelsLikeStopAndStopTwiceChangesNothing() {
        val task = queued("only step")
        runner.stop(input("2026-12-20T01:00:00Z"), OvernightPolicy.MODULE_OFF)
        val again = runner.stop(input("2026-12-20T01:00:01Z"), OvernightPolicy.MODULE_OFF)
        assertEquals(Action.Finished(OvernightPolicy.MODULE_OFF, null, false), again)
        assertEquals(BackgroundTaskStore.State.CANCELLED, tasks.get(task.id)?.state)
    }

    @Test fun aFailedStepIsNotRetried() {
        val task = queued("only step")
        assertNotNull(tasks.begin(task.id, "x"))
        assertTrue(tasks.pause(task.id, "x", "unverified_claim"))
        assertEquals(Action.Idle, runner.next(input("2026-12-20T01:00:00Z"), "w1"))
    }

    @Test fun theClosingRunClosesOnlyAnOpenNight() {
        queued("step one", "step two")
        assertEquals(Action.Idle, runner.close(input("2026-12-20T07:00:00Z")))
        runner.next(input("2026-12-20T01:00:00Z"), "w1")
        val closed = runner.close(input("2026-12-20T07:00:00Z")) as Action.Finished
        assertEquals(OvernightPolicy.WINDOW_CLOSED, closed.reason)
        assertTrue(closed.briefReady)
    }

    @Test fun tonightsCostIsUnknownRatherThanGuessed() {
        assertEquals(150L, OvernightRunner.spent(100L, 250L))
        assertNull(OvernightRunner.spent(null, 250L))
        assertNull(OvernightRunner.spent(100L, null))
        assertNull("the month rolled over during the night", OvernightRunner.spent(300L, 100L))
    }

    @Test fun providerPausedTaskRemainsVisibleButIsNotAutomaticallyRescheduled() {
        val task = queued("one step")
        runner.next(input("2026-12-20T01:00:00Z"), "w1")
        assertNotNull(tasks.begin(task.id, "w1"))
        assertTrue(tasks.pause(task.id, "w1", OvernightAuthorization.REAUTHORIZE))
        val finished = runner.next(input("2026-12-20T01:01:00Z"), "w2") as Action.Finished
        assertNull(finished.resumeAt)
        assertEquals(listOf(task.id), plan.snapshot().queue)
        assertEquals(Action.Idle, runner.next(input("2026-12-21T01:00:00Z"), "w3"))
        runner.stop(input("2026-12-21T01:00:00Z", stopped = true), OvernightPolicy.STOPPED)
        assertEquals(BackgroundTaskStore.State.CANCELLED, tasks.get(task.id)?.state)
        assertTrue(plan.snapshot().queue.isEmpty())
    }
}
