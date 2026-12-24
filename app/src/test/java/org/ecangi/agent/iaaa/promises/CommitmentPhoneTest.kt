package org.ecangi.agent.iaaa.promises

import org.ecangi.agent.iaaa.promises.CommitmentFixtures.TODAY
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.at
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalTime

class CommitmentPhoneTest {
    @Test fun anEventIsReadInBeirutTimeAndAnAllDayOneTakesNoHour() {
        val from = at("2026-12-24T14:00")
        assertEquals(CalendarSlot("Visit", TODAY, LocalTime.of(14, 0), LocalTime.of(15, 30)),
            CommitmentCalendar.slot("Visit", from, at("2026-12-24T15:30"), false))
        assertEquals(CalendarSlot("Night", TODAY, LocalTime.of(14, 0), null),
            CommitmentCalendar.slot("Night", from, at("2026-12-25T01:00"), false))
        assertEquals(CalendarSlot("Feast", TODAY, null, null),
            CommitmentCalendar.slot("Feast", from, at("2026-12-25T14:00"), true))
    }
}
