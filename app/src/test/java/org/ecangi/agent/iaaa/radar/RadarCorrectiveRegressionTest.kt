package org.ecangi.agent.iaaa.radar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.json.JSONObject

class RadarCorrectiveRegressionTest {
    @Test fun confirmedProfessionalProfileChangesRankWithoutInventingEligibility() {
        val notice = radarNotice().copy(title = "Logistics operations manager", location = "Lebanon")
        val record = radarRecord(notice = notice, evidence = radarEvidence(notice))
        val state = RadarState(config = RadarConfig("Lebanon", "id", false, false, true),
            records = listOf(record), lastScanAt = record.lastVerified)
        fun rank(value: String) = RadarRanker.rank(state,
            ConfirmedProfile("revision", listOf(ConfirmedFact("1", value, "memory:1"))), RADAR_NOW).single()
        assertEquals(Verification.CONFIRMED, record.verification)
        val relevant = rank("Logistics operations manager")
        val unrelated = rank("Classical violin performer")
        assertTrue(relevant.match.minimum > unrelated.match.minimum)
        assertEquals(Eligibility.UNKNOWN, relevant.match.eligibility)
        assertEquals(RankDisposition.REVIEW, relevant.disposition)
    }

    @Test fun semanticProfessionalAlignmentAcrossLanguages() {
        val notice = radarNotice().copy(title = "Supply chain coordinator", location = "Lebanon")
        val record = radarRecord(notice = notice, evidence = radarEvidence(notice))
        val state = RadarState(config = RadarConfig("Lebanon", "id", false, false, true),
            records = listOf(record), lastScanAt = record.lastVerified)
        fun score(value: String) = RadarRanker.rank(state,
            ConfirmedProfile("revision", listOf(ConfirmedFact("1", value, "memory:1"))),
            RADAR_NOW).single().match.minimum
        assertEquals(Verification.CONFIRMED, record.verification)
        assertTrue(score("مسؤول إدارة سلسلة الإمداد") > score("عازف موسيقى كلاسيكية"))
        assertTrue(score("Responsable de la chaîne logistique") > score("Violoniste classique"))
    }

    @Test fun secondPageUsesExplicitOffsetAndCompletesCoverage() {
        val config = RadarConfig("Lebanon", "id", false, false, true)
        val request = requireNotNull(ReliefWebAdapter.request(config, 100))
        assertEquals(100, JSONObject(request.body).getInt("offset"))
        val response = JSONObject().put("count", 0).put("totalCount", 100)
            .put("data", org.json.JSONArray())
        val found = ReliefWebAdapter.parse(response.toString(), RADAR_NOW, 100) as AcquisitionResult.Found
        assertFalse(found.moreAvailable)
    }

    @Test fun blockedDeliveryCanBeReservedAgainButUnknownCannot() {
        val store = RadarStateStore(object : RadarPersistence {
            var saved = RadarState()
            override fun read() = saved
            override fun write(next: RadarState) { saved = next }
        })
        val config = store.configure(RadarConfig("Lebanon", "id", true, true, true))
        val record = radarRecord()
        val scan = RadarScan(ScanState.COMPLETE, listOf(record), listOf(record), emptyMap(), 1)
        val first = requireNotNull(store.commit(config.generation, scan, RADAR_NOW, true))
        assertTrue(store.finishDelivery(first.generation, first.scanSerial, AlertDelivery.BLOCKED))
        assertFalse(store.snapshot().records.single().notified)
        val next = requireNotNull(store.commit(config.generation, scan, RADAR_NOW.plusSeconds(1), true))
        assertEquals(AlertDelivery.RESERVED, next.delivery)
        assertTrue(store.finishDelivery(next.generation, next.scanSerial, AlertDelivery.UNKNOWN))
        val last = requireNotNull(store.commit(config.generation, scan, RADAR_NOW.plusSeconds(2), true))
        assertEquals(AlertDelivery.UNKNOWN, last.delivery)
    }

    @Test fun repeatedIdenticalEvidenceDoesNotAccumulate() {
        val notice = radarNotice()
        var records = listOf(radarRecord(notice = notice, evidence = radarEvidence(notice)))
        repeat(30) { index ->
            val evidence = radarEvidence(notice).copy(receiptId = "repeat-$index",
                observedAt = RADAR_NOW.plusSeconds(index.toLong() + 1))
            val updated = radarRecord(notice = notice, evidence = evidence, now = evidence.observedAt)
            assertEquals(Verification.CONFIRMED, updated.verification)
            records = OpportunityDeduper.merge(records, listOf(updated))
        }
        assertEquals(1, records.size)
        assertEquals(1, records.single().evidence.size)
    }
}
