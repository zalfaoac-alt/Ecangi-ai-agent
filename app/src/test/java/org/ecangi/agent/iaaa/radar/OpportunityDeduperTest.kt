package org.ecangi.agent.iaaa.radar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OpportunityDeduperTest {
    private fun verifiedAt(seconds: Long, id: String, deadline: Long): OpportunityRecord {
        val notice = radarNotice().copy(deadline = RADAR_NOW.plusSeconds(deadline))
        return radarRecord(notice = notice,
            evidence = radarEvidence(notice).copy(receiptId = id, observedAt = RADAR_NOW.minusSeconds(seconds)))
    }

    @Test fun repeatedOfficialIdMergesEvidenceAndPreservesOwnerDecision() {
        val prior = verifiedAt(30, "old", 100).copy(decision = OwnerDecision.APPLIED, notified = true)
        val next = verifiedAt(5, "new", 200)
        val output = OpportunityDeduper.merge(listOf(prior), listOf(next))
        assertEquals(1, output.size)
        assertEquals(RADAR_NOW.plusSeconds(200), output.single().notice.deadline)
        assertEquals(setOf("old", "new"), output.single().evidence.map { it.receiptId }.toSet())
        assertEquals(OwnerDecision.APPLIED, output.single().decision)
        assertTrue(output.single().notified)
    }

    @Test fun staleOrUnverifiedRevisionCannotReplaceOfficialDeadline() {
        val prior = verifiedAt(5, "new", 200)
        val stale = verifiedAt(30, "old", 100)
        val lead = radarRecord(notice = radarNotice().copy(deadline = RADAR_NOW.plusSeconds(500),
            origin = NoticeOrigin.LEAD),
            evidence = radarEvidence().copy(receiptId = "lead", observedAt = RADAR_NOW))
        val merged = OpportunityDeduper.merge(listOf(prior), listOf(stale, lead))
        assertEquals(RADAR_NOW.plusSeconds(200),
            merged.single { it.verification == Verification.CONFIRMED }.notice.deadline)
    }

    @Test fun differentOfficialIdsCannotBeMergedByIdenticalTitles() {
        val first = radarRecord()
        val second = radarRecord(notice = radarNotice().copy(officialId = "8"))
        assertEquals(2, OpportunityDeduper.merge(emptyList(), listOf(first, second)).size)
    }

    @Test fun noIdExactCompositeMergesButDifferentLocationDoesNot() {
        val a = radarRecord(notice = radarNotice().copy(officialId = null))
        val b = radarRecord(notice = a.notice, evidence = radarEvidence(a.notice).copy(receiptId = "same"))
        val c = radarRecord(notice = a.notice.copy(location = "Other City"))
        assertEquals(2, OpportunityDeduper.merge(emptyList(), listOf(a, b, c)).size)
    }

    @Test fun equallyRecentConflictingOfficialRevisionsRemainUncertain() {
        val one = verifiedAt(5, "one", 100)
        val two = verifiedAt(5, "two", 200)
        val merged = OpportunityDeduper.merge(listOf(one), listOf(two)).single()
        assertEquals(Verification.PARTIAL, merged.verification)
        assertEquals(Opening.UNKNOWN, merged.opening(RADAR_NOW))
    }
    @Test fun ambiguousAliasIsNotDuplicatedAcrossScans() {
        val first = radarRecord()
        val second = radarRecord(notice = radarNotice().copy(officialId = "8"))
        val alias = radarRecord(notice = radarNotice().copy(officialId = null))
        val initial = OpportunityDeduper.merge(emptyList(), listOf(first, second, alias))
        assertEquals(3, initial.size)
        assertEquals(3, OpportunityDeduper.merge(initial, listOf(alias)).size)
    }
}
