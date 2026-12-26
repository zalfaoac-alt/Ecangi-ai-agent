package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.cleanv2.speaking
import java.time.LocalDateTime
import org.ecangi.agent.iaaa.schedule.ScheduleStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UpcomingRemindersTest {
    private val now = LocalDateTime.parse("2027-01-04T10:00")
    private val late = ScheduleStore.Entry("late", false, "2027-01-06T09:00", "x")
    private val soon = ScheduleStore.Entry("soon", false, "2027-01-04T11:00", "y")
    private val daily = ScheduleStore.Entry("daily", true, "07:00", "news")

    @Test fun theSoonestComesFirstAndWhatIsOverIsNotListed() {
        val done = late.copy(id = "done", enabled = false)
        assertEquals(listOf("soon", "daily", "late"),
            UpcomingReminders.list(listOf(late, done, daily, soon), now).map { it.id })
    }

    @Test fun oneHeHasJustCancelledStaysSoHeCanTakeItBack() {
        val cancelled = soon.copy(enabled = false)
        assertEquals(listOf("soon", "late"),
            UpcomingReminders.list(listOf(late, cancelled), now, setOf("soon")).map { it.id })
    }

    @Test fun theLineTellsWhenAndHowOften() = speaking("ar") {
        val repeating = soon.copy(repeat = "FREQ=DAILY", anchor = soon.time)
        assertTrue(UpcomingReminders.line(repeating, now).endsWith(" · كل يوم"))
        assertTrue(UpcomingReminders.line(daily, now).endsWith(" · مهمة يومية"))
        assertTrue(UpcomingReminders.line(soon, now).contains("2027"))
    }
}
