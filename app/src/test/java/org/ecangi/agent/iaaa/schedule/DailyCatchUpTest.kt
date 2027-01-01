package org.ecangi.agent.iaaa.schedule

import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Test

class DailyCatchUpTest {
    private val planned = LocalDateTime.parse("2027-01-04T07:00")
    private val daily = ScheduleStore.Entry("a", true, "07:00", "news", plannedFor = "2027-01-04T07:00")
    private fun decide(e: ScheduleStore.Entry, hours: Long) = DailyCatchUp.decide(e, planned.plusHours(hours))

    @Test fun aRunMissedAWhileAgoIsDoneLateAndAnOldOneIsSaid() {
        assertEquals(DailyCatchUp.Decision.RUN, decide(daily, 1))
        assertEquals(DailyCatchUp.Decision.LOST, decide(daily, 3))
        assertEquals(DailyCatchUp.Decision.NOTHING, decide(daily, -1))
    }

    @Test fun whatRanOrIsOffOrWasNeverPlannedIsLeftAlone() {
        assertEquals(DailyCatchUp.Decision.NOTHING, decide(daily.copy(lastRun = "2027-01-04T07:00"), 5))
        assertEquals(DailyCatchUp.Decision.LOST, decide(daily.copy(lastRun = "2027-01-03T07:00"), 5))
        assertEquals(DailyCatchUp.Decision.NOTHING, decide(daily.copy(enabled = false), 5))
        assertEquals(DailyCatchUp.Decision.NOTHING, decide(daily.copy(plannedFor = ""), 5))
        assertEquals(DailyCatchUp.Decision.NOTHING, decide(daily.copy(daily = false), 5))
    }
}
