package org.ecangi.agent.e2e

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.BackgroundTaskStore
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelProviderFactory
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.modules.ModuleRegistry
import org.ecangi.agent.iaaa.overnight.OvernightModule
import org.ecangi.agent.iaaa.overnight.OvernightRunner
import org.ecangi.agent.iaaa.overnight.OvernightWorker
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.json.JSONArray
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException
import java.time.Instant
import java.time.ZoneOffset
import java.util.concurrent.atomic.AtomicInteger

/**
 * Evidence for the owner's Phase 10 closure order: the production Stop listener (OvernightModule.kt:54-56), as the
 * app builds it through ModuleRegistry.forApp, on a real device. Every model request goes through the production
 * ModelProviderFactory and is counted; no paid provider is reached (the override fails every call).
 * "Restart" = every check after the Stop reads fresh store instances from disk.
 */
@RunWith(AndroidJUnit4::class)
class OvernightStopDeviceTest : InstrumentationBase() {
    private val app get() = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
    private val modelCalls = AtomicInteger()
    private val source = "123e4567-e89b-12d3-a456-426614174000"
    // Sunday 1:00 AM UTC: inside the night window and off-peak, so only the Stop can hold work back.
    private val night = Instant.parse("2026-12-20T01:00:00Z")

    private fun tasks() = OvernightModule.tasks(app)
    private fun plan() = OvernightModule.store(app)
    private fun input(stopped: Boolean, at: Instant = night) =
        OvernightRunner.Inputs(at, ZoneOffset.UTC, stopped, true, false, 0L)

    private fun proof() = BackgroundTaskStore.Verified(listOf(BackgroundTaskStore.Citation(
        "A synthetic verified finding for the Stop evidence.", "A synthetic verified finding for the Stop evidence.",
        source)), 0)

    /** A step body that sends one model request through the production factory, as research does. */
    private suspend fun requestModel(): BackgroundTaskStore.Verified {
        runCatching { ModelProviderFactory.create(app).complete(JSONArray(), JSONArray(), "auto") }
        return proof()
    }

    private fun queue(vararg steps: String) = tasks().create(steps.toList()).also { plan().enqueue(it.id) }

    private fun waitUntil(timeoutMs: Long, condition: () -> Boolean) {
        val end = System.currentTimeMillis() + timeoutMs
        while (!condition()) {
            check(System.currentTimeMillis() < end) { "condition not reached in $timeoutMs ms" }
            Thread.sleep(POLL_MS)
        }
    }

    @Before fun productionModuleAndCountingProvider() {
        ScreenPolicy.resume(byOwner = true)
        File(app.filesDir, "overnight").deleteRecursively()
        File(app.filesDir, "overnight_plan.json").delete()
        ModelProviderFactory.modelOverride = {
            object : LLMProvider {
                override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
                    modelCalls.incrementAndGet()
                    throw IOException("evidence provider: no request leaves the device")
                }
            }
        }
        ModuleRegistry.forApp(app) // builds the production OvernightModule and registers its Stop listener
    }

    @After fun liftStop() = ScreenPolicy.resume(byOwner = true)

    @Test fun stopThenImmediateReEnableNeverRevivesQueuedOrRunningWork() {
        val inFlight = queue("night step A1", "night step A2")
        val waiting = queue("night step B1")
        assertTrue(OvernightRunner(tasks(), plan()).next(input(false), "w1") is OvernightRunner.Action.RunStep)
        val step = requireNotNull(tasks().begin(inFlight.id, "w1"))

        ScreenPolicy.stopAll(byOwner = true)
        ScreenPolicy.resume(byOwner = true)

        waitUntil(TIMEOUT_MS) {
            listOf(inFlight.id, waiting.id).all { tasks().get(it)?.state == BackgroundTaskStore.State.CANCELLED }
        }
        // Fresh instances from disk: the cancellation is durable, not held in memory.
        assertTrue(plan().snapshot().queue.isEmpty())
        assertEquals(OvernightRunner.Action.Idle, OvernightRunner(tasks(), plan()).next(input(false), "w2"))
        assertFalse("late checkpoint", tasks().complete(inFlight.id, "w1", step.id, proof()))
        assertFalse(tasks().reclaimDeadLease(inFlight.id, "w1"))
        val result = runBlocking { OvernightWorker.runStep(tasks(), waiting.id, "w3") { requestModel() } }
        assertEquals(OvernightWorker.Companion.StepResult.DONE, result)
        assertEquals("no model request from a stopped task", 0, modelCalls.get())
        assertEquals(BackgroundTaskStore.State.CANCELLED, tasks().get(waiting.id)?.state)
    }

    @Test fun stopIsDurableBeforeAWorkerCanRunAfterAnImmediateReEnable() {
        val task = queue("night step C1", "night step C2")
        // Hold the task store's lock so the Stop listener's thread cannot finish before this thread acts: a legal
        // ordering, since the listener only starts a thread and stopAll() returns at once (OvernightModule.kt:54-56).
        val lockField = BackgroundTaskStore::class.java.getDeclaredField("lock").apply { isAccessible = true }
        val storeLock = lockField.get(null)
        val started = synchronized(requireNotNull(storeLock)) {
            ScreenPolicy.stopAll(byOwner = true)
            ScreenPolicy.resume(byOwner = true)
            // What a worker tick sees right after the re-enable: the flag is lifted, the tasks not yet cancelled.
            val action = OvernightRunner(tasks(), plan()).next(input(false), "w1")
            if (action is OvernightRunner.Action.RunStep) {
                runBlocking { OvernightWorker.runStep(tasks(), action.taskId, "w1") { requestModel() } }
            }
            modelCalls.get()
        }
        waitUntil(TIMEOUT_MS) { tasks().get(task.id)?.state == BackgroundTaskStore.State.CANCELLED }
        assertEquals("a model request started from a task the owner had stopped", 0, started)
    }

    private companion object {
        const val TIMEOUT_MS = 10_000L
        const val POLL_MS = 50L
    }
}
