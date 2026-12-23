package org.ecangi.agent.iaaa.schedule

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.coroutines.EmptyCoroutineContext

class DailyRunsTest {
    @Test fun switchingOffEndsATaskThatIsAlreadyRunning() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val run = async {
            runCatching {
                DailyRuns.whileOn({ true }, EmptyCoroutineContext) { started.complete(Unit); awaitCancellation() }
            }.exceptionOrNull()
        }
        started.await()
        DailyRuns.endAll()
        assertTrue(run.await() is CancellationException)
    }

    @Test fun aSwitchOffJustBeforeTheStartIsNotMissed() = runBlocking {
        var ran = false
        val off = runCatching { DailyRuns.whileOn({ false }, EmptyCoroutineContext) { ran = true } }
        val between = runCatching {
            DailyRuns.whileOn({ DailyRuns.endAll(); true }, EmptyCoroutineContext) { ran = true }
        }
        assertTrue(off.exceptionOrNull() is CancellationException)
        assertTrue(between.exceptionOrNull() is CancellationException)
        assertFalse(ran)
    }

    @Test fun anOrdinaryRunReturnsItsAnswer() = runBlocking {
        assertEquals(7, DailyRuns.whileOn({ true }, EmptyCoroutineContext) { 7 })
        DailyRuns.endAll()   // nothing left registered to cancel
    }
}
