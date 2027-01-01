package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.iaaa.promises.CommitmentPace
import org.ecangi.agent.iaaa.promises.CommitmentSettings
import org.junit.Assert.assertEquals
import org.junit.Test

class CommitmentSettingsViewTest {
    @Test fun aTapGoesThroughEveryPaceAndStartsAgain() {
        var pace = CommitmentPace.HALF_HOUR
        val seen = CommitmentPace.entries.map { pace.also { pace = after(CommitmentPace.entries, it) } }
        assertEquals(CommitmentPace.entries.toList(), seen)
        assertEquals(CommitmentPace.HALF_HOUR, pace)
        assertEquals(CommitmentSettings.BACKFILL.first(), after(CommitmentSettings.BACKFILL, 365))
    }
}
