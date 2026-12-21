package org.ecangi.agent.iaaa.overnight

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.ecangi.agent.iaaa.BackgroundTaskStore
import org.ecangi.agent.iaaa.overnight.OvernightWorker.Companion.StepResult
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.ecangi.agent.iaaa.spend.SpendMeter
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.time.Instant
import java.time.ZoneOffset
import java.util.concurrent.atomic.AtomicInteger

class OvernightWorkerTest {
    @get:Rule val temp = TemporaryFolder()

    private val now = Instant.parse("2026-12-20T01:00:00Z")
    private val source = "123e4567-e89b-12d3-a456-426614174000"
    private val tasks by lazy { BackgroundTaskStore(temp.newFolder("tasks")) }
    private val plan by lazy { OvernightStore(File(temp.root, "plan.json")) }
    private val runner by lazy { OvernightRunner(tasks, plan) }
    private val calls = AtomicInteger()

    private fun input(at: Instant, stopped: Boolean) =
        OvernightRunner.Inputs(at, ZoneOffset.UTC, stopped, true, false, 0L)

    private val finding = "A verified synthetic finding."
    private fun proof() =
        BackgroundTaskStore.Verified(listOf(BackgroundTaskStore.Citation(finding, finding, source)), 0)

    private fun queued() = tasks.create(listOf("step one", "step two")).also { plan.enqueue(it.id) }

    @After fun liftTheStop() = ScreenPolicy.resume(byOwner = true)

    @Test fun aWaitIsNeverNegative() {
        assertEquals(0L, OvernightWorker.delayMillis(now, now.minusSeconds(60)))
        assertEquals(0L, OvernightWorker.delayMillis(now, now))
        assertEquals(90_000L, OvernightWorker.delayMillis(now, now.plusSeconds(90)))
    }

    @Test fun onlyTheOwnersBudgetMakesAStepWaitInsteadOfFailing() {
        assertTrue(OvernightWorker.waitsForBudget(SpendMeter.BudgetReached(SpendMeter.DEEPSEEK, "budget reached")))
        assertFalse(OvernightWorker.waitsForBudget(IOException("HTTP 500")))
        assertFalse(OvernightWorker.waitsForBudget(IllegalStateException("unverified_claim")))
    }

    @Test fun theClosingRunIsMarkedApartFromTheStepChain() {
        assertNotEquals(OvernightWorker.MODE, OvernightWorker.CLOSE)
        assertEquals("close", OvernightWorker.CLOSE)
    }

    @Test fun stopDuringTheRequestCancelsTheCallInFlightAndAQuickReEnableRevivesNothing() = runBlocking {
        val task = queued()
        assertTrue(runner.next(input(now, stopped = false), "w1") is OvernightRunner.Action.RunStep)
        val started = CompletableDeferred<Unit>()
        val cancelled = CompletableDeferred<Unit>()
        val step = async {
            OvernightWorker.runStep(tasks, task.id, "w1") {
                calls.incrementAndGet()
                started.complete(Unit)
                try {
                    delay(60_000)
                } catch (e: CancellationException) {
                    cancelled.complete(Unit)
                    throw e
                }
                proof()
            }
        }
        started.await()
        ScreenPolicy.stopAll(byOwner = true)
        assertEquals(StepResult.STOPPED, withTimeout(5_000) { step.await() })
        withTimeout(5_000) { cancelled.await() }
        runner.stop(input(now.plusSeconds(1), stopped = true), OvernightPolicy.STOPPED)
        ScreenPolicy.resume(byOwner = true)
        assertEquals(OvernightRunner.Action.Idle, runner.next(input(now.plusSeconds(2), stopped = false), "w2"))
        assertEquals(BackgroundTaskStore.State.CANCELLED, tasks.get(task.id)?.state)
        assertEquals("the model was asked once, and never again after the Stop", 1, calls.get())
    }

    @Test fun aStopBeforeTheStepStartsSendsNothing() = runBlocking {
        val task = queued()
        ScreenPolicy.stopAll(byOwner = true)
        val result = OvernightWorker.runStep(tasks, task.id, "w1") { calls.incrementAndGet(); proof() }
        assertEquals(StepResult.STOPPED, result)
        assertEquals(0, calls.get())
        assertEquals(BackgroundTaskStore.State.QUEUED, tasks.get(task.id)?.state)
    }

    @Test fun aFailedStepIsPausedAndABudgetStopGoesBackToWaiting() = runBlocking {
        val failing = queued()
        val failed = OvernightWorker.runStep(tasks, failing.id, "w1") { throw IOException("HTTP 500") }
        assertEquals(StepResult.FAILED, failed)
        assertEquals(BackgroundTaskStore.State.PAUSED, tasks.get(failing.id)?.state)
        val budget = queued()
        val result = OvernightWorker.runStep(tasks, budget.id, "w2") {
            throw SpendMeter.BudgetReached(SpendMeter.DEEPSEEK, "budget reached")
        }
        assertEquals(StepResult.WAITS_FOR_BUDGET, result)
        assertEquals(BackgroundTaskStore.State.QUEUED, tasks.get(budget.id)?.state)
    }

    @Test fun aCompletedStepIsCheckpointed() = runBlocking {
        val task = queued()
        assertEquals(StepResult.DONE, OvernightWorker.runStep(tasks, task.id, "w1") { proof() })
        assertEquals(1, tasks.get(task.id)?.next)
    }
}
