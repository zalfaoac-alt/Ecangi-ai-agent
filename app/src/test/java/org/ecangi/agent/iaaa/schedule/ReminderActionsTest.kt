package org.ecangi.agent.iaaa.schedule

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDateTime

class ReminderActionsTest {
    @Test fun aPostponedReminderNeverComesEarlierThanAsked() {
        assertEquals("2026-12-26T12:11", ReminderActions.again(LocalDateTime.parse("2026-12-26T12:00:40"), 10))
        assertEquals("2026-12-26T12:10", ReminderActions.again(LocalDateTime.parse("2026-12-26T12:00:00"), 10))
        assertEquals("2026-12-27T00:30", ReminderActions.again(LocalDateTime.parse("2026-12-26T23:30:00"), 60))
        assertEquals("2026-12-27T12:00", ReminderActions.again(LocalDateTime.parse("2026-12-26T12:00:00"), 24 * 60))
        assertEquals(listOf(10, 60, 24 * 60), ReminderActions.CHOICES)
        assertEquals(3, ReminderActions.CHOICES.map(ReminderActions::label).toSet().size)
        assertEquals(3, ReminderActions.CHOICES.map(ReminderActions::later).toSet().size)
    }

    @Test fun aWaitingReminderIsPutOffFromItsOwnHourAndASeriesKeepsItsRule() {
        val now = LocalDateTime.parse("2027-01-04T08:00:10")
        val waiting = ScheduleStore.Entry("a", false, "2027-01-04T09:00", "x",
            repeat = "FREQ=DAILY", anchor = "2027-01-01T09:00")
        val moved = ReminderActions.postponed(waiting, now, 60)
        assertEquals("2027-01-04T10:00", moved.time)
        assertEquals(waiting.repeat to waiting.anchor, moved.repeat to moved.anchor)
        assertEquals("the day after, it is back at its hour", "2027-01-05T09:00",
            ReminderDelivery.settled(moved, ReminderDelivery.POSTED, LocalDateTime.parse("2027-01-04T10:00:05")).time)
        val overdue = waiting.copy(time = "2027-01-04T07:00", repeat = "", anchor = "")
        assertEquals("2027-01-04T08:11", ReminderActions.postponed(overdue, now, 10).time)
    }
}
