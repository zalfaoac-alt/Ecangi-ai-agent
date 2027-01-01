package org.ecangi.agent.iaaa.predictive

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.ecangi.agent.iaaa.predictive.PredictiveFixture.Companion.signal
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.random.Random

/** Real threads against the real runtime: the owner's Stop, consent and answers race a review and its alert. */
class PredictiveConcurrencyTest {
    @get:Rule val dir = TemporaryFolder()
    private val fixture by lazy { PredictiveFixture(dir.root) }
    private val runtime get() = fixture.runtime
    private val random = Random(20261223)
    @After fun resume() = ScreenPolicy.resume(byOwner = true)

    private fun alerts() = fixture.device.log.count { it == "alert" }

    /** Runs [end] while an alert is being sent, and returns how many alerts were sent after [end] had returned. */
    private suspend fun alertsAfter(round: Int, end: () -> Unit): Int {
        val row = signal("item-$round")
        fixture.evidence.promises = { listOf(row) }
        fixture.consent(daily = true)
        val result = requireNotNull(fixture.scan(background = true))
        return withTimeout(TIMEOUT_MS) {
            coroutineScope {
                val sending = async(Dispatchers.IO) { runCatching { runtime.notify(fixture.registry, result) } }
                val sentBefore = async(Dispatchers.IO) {
                    spin()
                    end()
                    runtime.synchronizedLog()
                }
                val before = sentBefore.await()
                sending.await()
                alerts() - before
            }
        }
    }

    /** Reads the log behind the same fence that every alert passes. */
    private fun PredictiveRuntime.synchronizedLog(): Int = synchronized(fixture.registry) { alerts() }
    private fun spin() = repeat(random.nextInt(SPIN)) { Thread.onSpinWait() }

    @Test fun noAlertLeavesAfterStopHasReturned() = runBlocking {
        repeat(ROUNDS) { round ->
            assertEquals("round $round", 0, alertsAfter(round) { ScreenPolicy.stopAll() })
            ScreenPolicy.resume()
        }
        println("alerts that left before Stop: ${alerts()} of $ROUNDS rounds")
    }

    @Test fun noAlertLeavesAfterANewConsentHasReplacedItsOwn() = runBlocking {
        repeat(ROUNDS) { round ->
            assertEquals("round $round", 0, alertsAfter(round) { fixture.consent(daily = false) })
        }
    }

    @Test fun anItemCompletedBeforeTheAlertIsReadAgainIsNeverAlerted() = runBlocking {
        repeat(ROUNDS) { round ->
            var rows = listOf(signal("done-$round"))
            fixture.evidence.promises = { rows }
            fixture.consent(daily = true)
            val result = requireNotNull(fixture.scan(background = true))
            val before = alerts()
            rows = emptyList()
            val sent = launch(Dispatchers.IO) { runCatching { runtime.notify(fixture.registry, result) } }
            sent.join()
            assertEquals("round $round", before, alerts())
        }
    }

    @Test fun afterManyOverlappingReviewsOnlyTheNewestIsShown() = runBlocking {
        val state = PredictiveReviewState(runtime, fixture.registry)
        fixture.evidence.duringReview = { Thread.sleep(random.nextLong(3)) }
        repeat(ROUNDS) { round ->
            val row = signal("newest-$round")
            fixture.evidence.promises = { listOf(row) }
            fixture.consent()
            val consent = runtime.consent.value
            val older = List(4) {
                launch { state.reload(consent) }.also { job -> delay(random.nextLong(3));
                    if (it % 2 == 0) job.cancel() }
            }
            val newest = launch { state.reload(consent) }
            withTimeout(TIMEOUT_MS) { (older + newest).forEach { it.join() } }
            assertEquals("round $round", listOf(row.title), state.visible()?.cards?.single()?.titles)
            assertFalse(state.busy || state.failed || state.evidenceChanged)
        }
        assertTrue(alerts() == 0)
    }

    private companion object {
        const val ROUNDS = 150
        const val SPIN = 20_000
        const val TIMEOUT_MS = 10_000L
    }
}
