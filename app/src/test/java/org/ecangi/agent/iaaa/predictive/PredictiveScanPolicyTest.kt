package org.ecangi.agent.iaaa.predictive

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class PredictiveScanPolicyTest {
    private val enabled = PredictiveConsent("epoch-a", promises = true, radar = false, daily = true)

    @Test fun disabledOrRevokedScopeCannotRunAndOldWorkerNeverRevives() {
        assertTrue(PredictiveScanPolicy.admitted(enabled, "epoch-a", true, true, false))
        assertFalse(PredictiveScanPolicy.admitted(enabled, "epoch-b", true, true, false))
        assertFalse(PredictiveScanPolicy.admitted(enabled, "epoch-a", true, false, false))
        assertFalse(PredictiveScanPolicy.admitted(enabled, "epoch-a", true, true, true))
        assertFalse(PredictiveScanPolicy.admitted(enabled.copy(daily = false), "epoch-a", true, true, false))
        assertFalse(PredictiveScanPolicy.admitted(enabled.copy(promises = false), "epoch-a", false, true, false))
        assertTrue(PredictiveScanPolicy.admitted(enabled.copy(daily = false), "epoch-a", false, true, false))
    }

    @Test fun onlyUrgentNewCardsNotifyAndExistingReceiptIsNotRepeated() {
        fun item(id: String, urgency: Urgency) =
            Prediction(id, PredictionKind.UPCOMING_REVIEW, listOf(id), LocalDate.of(2026,12,22), 100,
                Confidence.RECORDED_ONLY, urgency, emptyList())
        val cards = listOf(item("a", Urgency.OVERDUE), item("b", Urgency.IMMINENT), item("later", Urgency.LATER))
        assertEquals(setOf("b"), PredictiveScanPolicy.newAlerts(cards, setOf("a")))
        assertTrue(PredictiveScanPolicy.newAlerts(cards, setOf("a","b")).isEmpty())
    }
}
