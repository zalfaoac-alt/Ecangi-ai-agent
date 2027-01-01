package org.ecangi.agent.iaaa.promises

import org.junit.Assert.assertEquals
import org.junit.Test

class CommitmentWorkerTest {
    @Test fun androidWakesItAsOftenAsTheFasterPaceNeedsAndAtLeastHourly() {
        fun wake(search: CommitmentPace, alerts: CommitmentPace) =
            CommitmentWorker.wakeMinutes(CommitmentSettings(search = search, alerts = alerts))
        assertEquals(30, wake(CommitmentPace.HALF_HOUR, CommitmentPace.DAILY))
        assertEquals(30, wake(CommitmentPace.DAILY, CommitmentPace.HALF_HOUR))
        assertEquals("fixed hours are met within the hour", 60, wake(CommitmentPace.DAILY, CommitmentPace.TWICE_DAILY))
    }
}
