package org.ecangi.agent.iaaa.predictive

import androidx.work.ListenableWorker
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PredictiveWorkerTest {
    @Test fun onlyAnOpaquePersistedConsentTokenCanAdmitBackgroundWork() {
        assertFalse(PredictiveWorker.validToken(null))
        assertFalse(PredictiveWorker.validToken(""))
        assertFalse(PredictiveWorker.validToken("fake"))
        assertTrue(PredictiveWorker.validToken("0f8fad5b-d9cb-469f-a165-70867728950e"))
    }
    @Test fun notificationCopyNeverDependsOnSourceEvidence() {
        assertEquals("Predictive Intelligence", PredictiveNotification.copy("en").first)
        assertEquals("الذكاء الاستباقي", PredictiveNotification.copy("ar").first)
        assertEquals("Intelligence prédictive", PredictiveNotification.copy("fr").first)
        assertEquals(PredictiveNotification.copy("en"), PredictiveNotification.copy("unknown"))
    }

    @Test fun changedEvidenceIsRetriedTwiceThenEndsAndOtherFailuresEndAtOnce() = runBlocking {
        val changed: suspend () -> Unit = { throw PredictiveEvidenceChanged() }
        assertEquals(ListenableWorker.Result.success(), PredictiveWorker.attempt(0) { })
        assertEquals(ListenableWorker.Result.retry(), PredictiveWorker.attempt(0, changed))
        assertEquals(ListenableWorker.Result.retry(), PredictiveWorker.attempt(1, changed))
        assertEquals(ListenableWorker.Result.failure(), PredictiveWorker.attempt(2, changed))
        assertEquals(ListenableWorker.Result.failure(), PredictiveWorker.attempt(0) { error("unreadable") })
    }

    @Test fun ownerStopIsNeverReportedAsAFinishedOrRetriedRun() = runBlocking {
        val stopped = runCatching { PredictiveWorker.attempt(0) { throw CancellationException("owner Stop") } }
        assertTrue(stopped.exceptionOrNull() is CancellationException)
    }
}
