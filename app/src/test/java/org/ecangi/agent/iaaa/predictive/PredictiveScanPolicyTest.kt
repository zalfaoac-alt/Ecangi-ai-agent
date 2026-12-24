package org.ecangi.agent.iaaa.predictive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking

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

    @Test fun evidenceChangeIsDistinctFromOwnerStop() {
        val changed = runCatching { PredictiveScanPolicy.verifyEvidence({ true }) { false } }.exceptionOrNull()
        assertTrue(changed is PredictiveEvidenceChanged)
        val revoked = runCatching {
            PredictiveScanPolicy.verifyEvidence({ false }) { error("revoked evidence read") }
        }.exceptionOrNull()
        assertTrue(revoked is CancellationException)
        var active = true
        val stoppedDuringRead = runCatching {
            PredictiveScanPolicy.verifyEvidence({ active }) { active = false; false }
        }.exceptionOrNull()
        assertTrue(stoppedDuringRead is CancellationException)
    }

    @Test fun changedEvidenceRescansOnceAndRealStopNeverRetries() = runBlocking {
        var calls = 0
        val result = PredictiveScanPolicy.retryEvidenceOnce {
            calls++
            if (calls == 1) throw PredictiveEvidenceChanged()
            "fresh"
        }
        assertEquals("fresh", result)
        assertEquals(2, calls)
        calls = 0
        val repeated = runCatching {
            PredictiveScanPolicy.retryEvidenceOnce<String> { calls++; throw PredictiveEvidenceChanged() }
        }.exceptionOrNull()
        assertTrue(repeated is PredictiveEvidenceChanged)
        assertEquals(2, calls)
        calls = 0
        val cancelled = runCatching {
            PredictiveScanPolicy.retryEvidenceOnce<String> { calls++; throw CancellationException("owner Stop") }
        }.exceptionOrNull()
        assertTrue(cancelled is CancellationException)
        assertEquals(1, calls)
    }

    @Test fun backgroundEvidenceChangeGetsBoundedWorkManagerRetries() {
        assertTrue(PredictiveScanPolicy.retryWorkerAfterChange(0))
        assertTrue(PredictiveScanPolicy.retryWorkerAfterChange(1))
        assertFalse(PredictiveScanPolicy.retryWorkerAfterChange(2))
        assertFalse(PredictiveScanPolicy.retryWorkerAfterChange(100))
    }

    @Test fun timeUsesOwnerEnglishDateAndBeirutDaylightOffset() {
        assertEquals("Dec 22, 2026, 2:00 PM", PredictiveScanPolicy.displayedTime(Instant.parse("2026-12-22T12:00:00Z")))
        assertEquals("Jul 2, 2026, 1:30 AM", PredictiveScanPolicy.displayedTime(Instant.parse("2026-07-01T22:30:00Z")))
    }

    @Test fun moreThanTwoHundredActiveAlertsNeverRepeat() {
        val active = (1..201).mapTo(linkedSetOf()) { "active-$it" }
        val ledger = PredictiveScanPolicy.alertLedger(active, emptySet())
        assertTrue(PredictiveScanPolicy.newAlerts(active, ledger).isEmpty())
        // One new item alerts once and evicts no active item.
        val grown = active + "new"
        assertEquals(setOf("new"), PredictiveScanPolicy.newAlerts(grown, ledger))
        val next = PredictiveScanPolicy.alertLedger(grown, ledger)
        assertTrue(PredictiveScanPolicy.newAlerts(grown, next).isEmpty())
    }

    @Test fun anAbsentAlertStaysRememberedUntilTheLedgerIsFull() {
        assertEquals(setOf("active", "ended", "new"),
            PredictiveScanPolicy.alertLedger(setOf("active", "new"), setOf("active", "ended")))
        val active = (1..PredictiveScanPolicy.MAX_REMEMBERED - 1).mapTo(linkedSetOf()) { "active-$it" }
        val full = PredictiveScanPolicy.alertLedger(active, setOf("ended-1", "ended-2", "ended-3"))
        assertEquals(PredictiveScanPolicy.MAX_REMEMBERED, full.size)
        assertTrue(full.containsAll(active))
        val over = active + setOf("more-1", "more-2")
        assertEquals(over, PredictiveScanPolicy.alertLedger(over, setOf("ended")))
    }
}
