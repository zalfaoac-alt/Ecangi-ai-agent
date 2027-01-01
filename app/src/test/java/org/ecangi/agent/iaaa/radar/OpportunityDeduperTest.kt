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

    @Test fun theLaterScanDecidesEvenWhenTheClockRepeatsOrGoesBack() {
        val earlier = verifiedAt(5, "one", 100).pending().saved(1).copy(decision = OwnerDecision.SAVED)
        listOf(5L, 30L).forEach { seconds ->
            val later = verifiedAt(seconds, "two", 200).pending()
            val merged = OpportunityDeduper.merge(listOf(earlier), listOf(later)).single().saved(2)
            assertEquals(Verification.CONFIRMED, merged.verification)
            assertEquals(RADAR_NOW.plusSeconds(200), merged.notice.deadline)
            assertEquals(2L, merged.scan)
            assertEquals(mapOf("one" to 1L, "two" to 2L), merged.evidence.associate { it.receiptId to it.scan })
            assertEquals(OwnerDecision.SAVED, merged.decision)
            val delayed = OpportunityDeduper.merge(listOf(merged), listOf(earlier)).single()
            assertEquals(RADAR_NOW.plusSeconds(200), delayed.notice.deadline)
        }
    }

    @Test fun ambiguousAliasIsNotDuplicatedAcrossScans() {
        val first = radarRecord()
        val second = radarRecord(notice = radarNotice().copy(officialId = "8"))
        val alias = radarRecord(notice = radarNotice().copy(officialId = null))
        val initial = OpportunityDeduper.merge(emptyList(), listOf(first, second, alias))
        assertEquals(3, initial.size)
        assertEquals(3, OpportunityDeduper.merge(initial, listOf(alias)).size)
    }

    @Test fun changedThenRestoredDeadlineKeepsHistoryAndStableRefreshDoesNotGrowIt() {
        val original = verifiedAt(30, "original", 100).copy(decision = OwnerDecision.SAVED)
        val changed = verifiedAt(20, "changed", 200)
        val restored = verifiedAt(10, "restored", 100)
        val refreshed = verifiedAt(5, "refresh", 100)
        val history = OpportunityDeduper.merge(listOf(original), listOf(changed, restored, refreshed)).single()
        assertEquals(RADAR_NOW.plusSeconds(100), history.notice.deadline)
        assertEquals(setOf("original", "changed", "refresh"), history.evidence.map { it.receiptId }.toSet())
        assertEquals(OwnerDecision.SAVED, history.decision)
    }

    @Test fun twoIndependentSourceReceiptsRefreshWithoutAccumulatingStableEvidence() {
        val notice = radarNotice().copy(deadline = RADAR_NOW.plusSeconds(100))
        fun receipt(source: String, seconds: Long) = radarRecord(notice,
            radarEvidence(notice).copy(sourceId = source, receiptId = "$source:$seconds",
                observedAt = RADAR_NOW.minusSeconds(seconds)), radarPolicy(id = source))
        var records = listOf(receipt("jobs", 40))
        records = OpportunityDeduper.merge(records, listOf(receipt("other", 39)))
        repeat(10) { index ->
            records = OpportunityDeduper.merge(records,
                listOf(receipt("jobs", 38L - index * 2), receipt("other", 37L - index * 2)))
        }
        assertEquals(1, records.size)
        assertEquals(2, records.single().evidence.size)
        assertEquals(setOf("jobs", "other"), records.single().evidence.map { it.sourceId }.toSet())
    }
}
