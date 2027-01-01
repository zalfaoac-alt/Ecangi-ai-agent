package org.ecangi.agent.iaaa.radar

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelTurn
import org.json.JSONArray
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

    /** Multilingual synthetic responses exercise the actual production consent/assessment/ranking path.
     * This does not measure the semantic accuracy of a live provider. */
    @Test fun semanticProfessionalAlignmentAcrossLanguages() = runBlocking {
        val notice = radarNotice().copy(title = "Supply chain coordinator", location = "Lebanon")
        val record = radarRecord(notice = notice, evidence = radarEvidence(notice))
        assertEquals(Verification.CONFIRMED, record.verification)
        val assessedAt = checkNotNull(record.lastVerified)
        suspend fun score(value: String, aligned: Boolean): Double {
            val profile = ConfirmedProfile("revision", listOf(ConfirmedFact("1", value, "memory:1")))
            val consent = RadarSemanticConsent("primary", "revision", setOf("1"))
            val config = RadarConfig("Lebanon", "id", false, false, true, semanticConsent = consent)
            val provider = object : LLMProvider {
                override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
                    val request = JSONObject(messages.getJSONObject(1).getString("content"))
                    assertEquals(value, request.getJSONArray("profile_facts").getJSONObject(0).getString("text"))
                    assertEquals(notice.title, request.getJSONArray("opportunity_titles").getJSONObject(0).getString(
                        "title"))
                    val row = JSONObject().put("i", 1).put("verdict", if (aligned) "aligned" else "unrelated")
                        .put("fact", if (aligned) 1 else JSONObject.NULL).put("quote", if (aligned) value else "")
                    return ModelTurn(JSONObject().put("items", JSONArray().put(row)).toString())
                }
            }
            val assessed = RadarSemanticMatcher.assess(listOf(record), config, profile, "primary", false, false,
                assessedAt, { true }) { provider }
            val state = RadarState(config = config, records = assessed, lastScanAt = assessedAt)
            val ranked = RadarRanker.rank(state, profile, RADAR_NOW, "primary").single()
            assertEquals(Eligibility.UNKNOWN, ranked.match.eligibility)
            assertTrue(MatchCriterion.SKILLS in ranked.match.unknownCriteria)
            assertEquals(RankDisposition.REVIEW, ranked.disposition)
            return ranked.match.minimum
        }
        assertTrue(score("مسؤول إدارة سلسلة الإمداد", true) > score("عازف موسيقى كلاسيكية", false))
        assertTrue(score("Responsable de la chaîne logistique", true) > score("Violoniste classique", false))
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
