package org.ecangi.agent.iaaa.schedule

import java.time.LocalDateTime
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReminderRequestTest {
    private val monday = LocalDateTime.parse("2027-01-04T09:00")
    private val kept = ScheduleStore.Entry("a", false, "2027-01-04T08:00", "x")
    private fun problem(more: ScheduleReceipt.More, existing: ScheduleStore.Entry? = null, known: Boolean = true) =
        ReminderRequest.problem(more, monday, existing) { known }

    @Test fun aPlainOrRepeatingOrMovedReminderIsAccepted() {
        assertNull(problem(ScheduleReceipt.More()))
        assertNull(problem(ScheduleReceipt.More(repeat = "FREQ=WEEKLY;BYDAY=MO", about = "task:1")))
        assertNull(problem(ScheduleReceipt.More(move = "a"), kept))
    }

    @Test fun whatCannotBeKeptIsRefusedWithTheReason() {
        assertTrue(problem(ScheduleReceipt.More(repeat = "often"))!!.contains("RFC 5545"))
        assertTrue(problem(ScheduleReceipt.More(repeat = "FREQ=WEEKLY;BYDAY=TU"))!!.contains("2027-01-05T09:00"))
        assertTrue(problem(ScheduleReceipt.More(repeat = "FREQ=DAILY;UNTIL=20260101"))!!.contains("no occasion"))
        assertTrue(problem(ScheduleReceipt.More(about = "task:none"), known = false)!!.contains("about"))
        assertTrue(problem(ScheduleReceipt.More(move = "none"))!!.contains("no reminder with this id"))
        val daily = kept.copy(daily = true, time = "07:00")
        assertTrue(problem(ScheduleReceipt.More(move = "a"), daily)!!.contains("daily"))
        assertTrue(problem(ScheduleReceipt.More(repeat = "FREQ=DAILY", move = "a"), kept)!!.contains("only moves"))
    }
}
