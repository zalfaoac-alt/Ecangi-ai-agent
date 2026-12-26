package org.ecangi.agent.iaaa.schedule

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDateTime

class ReminderActionsTest {
    @Test fun aPostponedReminderNeverComesEarlierThanAsked() {
        assertEquals("2026-12-26T12:11", ReminderActions.again(LocalDateTime.parse("2026-12-26T12:00:40"), 10))
        assertEquals("2026-12-26T12:10", ReminderActions.again(LocalDateTime.parse("2026-12-26T12:00:00"), 10))
        assertEquals("2026-12-27T00:30", ReminderActions.again(LocalDateTime.parse("2026-12-26T23:30:00"), 60))
        assertEquals(listOf(10, 60), ReminderActions.CHOICES)
    }
}
