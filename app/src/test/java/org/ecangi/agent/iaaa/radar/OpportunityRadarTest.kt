package org.ecangi.agent.iaaa.radar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OpportunityRadarTest {
    @Test fun prohibitedSourceNeverDispatchesAndBudgetPreservesVerifiedResult() {
        val ids = mutableListOf<String>()
        val registry = OpportunitySourceRegistry(listOf(radarPolicy("blocked",
            permission = SourcePermission.PROHIBITED),
            radarPolicy(), radarPolicy("later")))
        val engine = OpportunityRadar(registry)
        val outcome = engine.scan(RadarScanRequest(listOf("blocked", "jobs", "later"), emptyList(), 1, RADAR_NOW),
            { true }) { id ->
            ids += id
            AcquisitionResult.Found(listOf(radarNotice() to radarEvidence()))
        }
        assertEquals(listOf("jobs"), ids)
        assertEquals(ScanState.BUDGET_EXHAUSTED, outcome.state)
        assertEquals(1, outcome.records.size)
        assertEquals(Verification.CONFIRMED, outcome.records.single().verification)
        assertEquals(setOf("blocked"), outcome.unavailable.keys)
    }

    @Test fun previouslyNotifiedOrRejectedRecordNeverRaisesAnotherAlert() {
        val registry = OpportunitySourceRegistry(listOf(radarPolicy()))
        val engine = OpportunityRadar(registry)
        val prior = radarRecord().copy(notified = true, decision = OwnerDecision.REJECTED)
        val outcome = engine.scan(RadarScanRequest(listOf("jobs"), listOf(prior), 1, RADAR_NOW), { true }) {
            AcquisitionResult.Found(listOf(radarNotice() to radarEvidence()))
        }
        assertTrue(outcome.newAlerts.isEmpty())
        assertEquals(OwnerDecision.REJECTED, outcome.records.single().decision)
    }

    @Test fun stopDuringAcquisitionDropsLateResultsAndEmitsNoAlerts() {
        val engine = OpportunityRadar(OpportunitySourceRegistry(listOf(radarPolicy())))
        var active = true
        val outcome = engine.scan(RadarScanRequest(listOf("jobs"), emptyList(), 1, RADAR_NOW), { active }) {
            active = false
            AcquisitionResult.Found(listOf(radarNotice() to radarEvidence()))
        }
        assertEquals(ScanState.STOPPED, outcome.state)
        assertTrue(outcome.records.isEmpty())
        assertTrue(outcome.newAlerts.isEmpty())
    }

    @Test fun providerFailureIsNotAnEmptySuccessfulScanAndPreservesPriorState() {
        val engine = OpportunityRadar(OpportunitySourceRegistry(listOf(radarPolicy())))
        val prior = radarRecord()
        val outcome = engine.scan(RadarScanRequest(listOf("jobs"), listOf(prior), 1, RADAR_NOW), { true }) {
            AcquisitionResult.Unavailable(SourceFailure.ACCESS_FAILED)
        }
        assertEquals(ScanState.DEGRADED, outcome.state)
        assertEquals(listOf(prior), outcome.records)
        assertTrue(outcome.newAlerts.isEmpty())
    }

    @Test fun mismatchedReceiptSourceIsNotAcceptedAndCannotGenerateAnAlert() {
        val engine = OpportunityRadar(OpportunitySourceRegistry(listOf(radarPolicy(), radarPolicy("other"))))
        val outcome = engine.scan(RadarScanRequest(listOf("jobs"), emptyList(), 1, RADAR_NOW), { true }) {
            AcquisitionResult.Found(listOf(radarNotice() to radarEvidence().copy(sourceId = "other")))
        }
        assertEquals(ScanState.DEGRADED, outcome.state)
        assertTrue(outcome.records.isEmpty())
        assertTrue(outcome.newAlerts.isEmpty())
    }

    @Test fun repeatedSourceIdDispatchedOnceAndOnlyDocumentedNonExpiredItemsAreAlerted() {
        val engine = OpportunityRadar(OpportunitySourceRegistry(listOf(radarPolicy())))
        var calls = 0
        val outcome = engine.scan(RadarScanRequest(listOf("jobs", "jobs"), emptyList(), 5, RADAR_NOW), { true }) {
            calls++
            val open = radarNotice().copy(deadline = RADAR_NOW.plusSeconds(120))
            val expired = radarNotice().copy(officialId = "expired", deadline = RADAR_NOW.minusSeconds(1))
            AcquisitionResult.Found(listOf(open to radarEvidence(open), expired to radarEvidence(expired)))
        }
        assertEquals(1, calls)
        assertEquals(1, outcome.newAlerts.size)
        assertEquals("7", outcome.newAlerts.single().notice.officialId)
    }
}
