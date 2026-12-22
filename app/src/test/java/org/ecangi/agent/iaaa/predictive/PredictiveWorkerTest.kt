package org.ecangi.agent.iaaa.predictive

import org.junit.Assert.*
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
}
