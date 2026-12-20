package org.ecangi.agent.iaaa.radar

import org.junit.Assert.assertEquals
import org.junit.Test

class RadarRankerTest {
    @Test fun currentStructuredCountryCanContributeButEligibilityCannotBeInvented() {
        val notice = radarNotice().copy(location = "Lebanon")
        val record = radarRecord(notice = notice, evidence = radarEvidence(notice))
        val state = RadarState(config = RadarConfig("Lebanon", "id", false, false, true),
            records = listOf(record), lastScanAt = record.lastVerified)
        val rank = RadarRanker.rank(state, ConfirmedProfile("current", emptyList()), RADAR_NOW).single()
        assertEquals(5.0, rank.match.minimum, 0.0)
        assertEquals(100.0, rank.match.maximum, 0.0)
        assertEquals(Eligibility.UNKNOWN, rank.match.eligibility)
        assertEquals(RankDisposition.REVIEW, rank.disposition)
        val stale = RadarRanker.rank(state.copy(lastScanAt = RADAR_NOW.plusSeconds(2)), null, RADAR_NOW).single()
        assertEquals(Verification.PARTIAL, stale.record.verification)
        assertEquals(0.0, stale.match.minimum, 0.0)
    }
}
