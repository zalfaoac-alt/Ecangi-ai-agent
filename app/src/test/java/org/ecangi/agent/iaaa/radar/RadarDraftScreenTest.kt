package org.ecangi.agent.iaaa.radar

import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RadarDraftScreenTest {
    @Test fun missingCurrentRecordAndChangedProfileCannotGenerateDraft() {
        val profile = ConfirmedProfile("one", listOf(ConfirmedFact("fact", "Confirmed", "memory:fact")))
        assertNull(buildRadarDraft(null, profile, DraftFacts(profile.revision, profile, listOf("fact")), true,
            RADAR_NOW))
        assertTrue(buildRadarDraft(radarRecord(), profile.copy(revision = "two"),
            DraftFacts(profile.revision, profile, listOf("fact")), true, RADAR_NOW) is DraftResult.Rejected)
    }
}
