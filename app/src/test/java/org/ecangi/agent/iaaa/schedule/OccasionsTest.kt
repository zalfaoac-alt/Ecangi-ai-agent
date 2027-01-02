package org.ecangi.agent.iaaa.schedule

import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Dot, NTF-R1(a): an alarm or a recovery that comes twice, late or early. */
class OccasionsTest {
    private val zone = ZoneId.of("Asia/Beirut")
    private val now = LocalDateTime.parse("2026-12-26T17:58:20")
    private val series = ScheduleStore.Entry("a", false, "2026-12-26T17:58", "x",
        repeat = "FREQ=DAILY", anchor = "2026-12-26T17:58")
    private fun rings(e: ScheduleStore.Entry, occasion: String, at: LocalDateTime = now) =
        Occasions.rings(e, occasion, at.atZone(zone))

    @Test fun lateDuplicateAlarmMustNotRingTheNextOccurrence() {
        assertTrue(rings(series, series.occasion))
        val after = ReminderDelivery.settled(series, ReminderDelivery.POSTED, now)
        assertEquals("2026-12-27T17:58", after.occasion)
        assertFalse("the first alarm once more", rings(after, series.occasion))
        assertFalse("an alarm without an occasion", rings(after, ""))
        assertFalse("the next one, a day early", rings(after, after.occasion))
        assertTrue("the next one in its own time", rings(after, after.occasion, now.plusDays(1)))
        assertFalse("yesterday's recovery, though today's is due", rings(after, series.occasion, now.plusDays(1)))
    }

    @Test fun lateIsStillDeliveredAndMovedOrSwitchedOffIsNot() {
        val once = series.copy(repeat = "", anchor = "")
        assertTrue(rings(once, once.occasion, now.plusDays(3)))
        assertFalse(rings(once.copy(enabled = false), once.occasion))
        val moved = ReminderRequest.moved(once, now.plusHours(1), "")
        assertFalse("Dot, THIRD-03: the old alarm must not use up the postponed one", rings(moved, once.occasion))
        assertFalse(rings(moved, ""))
        assertFalse(rings(moved, once.occasion, now.plusHours(2)))
        assertTrue(rings(moved, moved.occasion, now.plusHours(2)))
    }

    @Test fun aPinnedReminderIsJudgedByItsInstantInAnyZone() {
        val pinned = series.copy(repeat = "", anchor = "", pinnedInstant = Instant.parse("2026-12-26T15:58:00Z"))
        assertTrue(rings(pinned, pinned.occasion))
        assertTrue(Occasions.rings(pinned, pinned.occasion, now.minusHours(1).atZone(ZoneId.of("Europe/Paris"))))
        assertFalse(rings(pinned, pinned.occasion, now.minusMinutes(1)))
    }

    @Test fun secondOccurrenceOfAnOverlappedLocalHourIsNotMistakenForTheFirst() {
        val ny = ZoneId.of("America/New_York")
        val clock = LocalDateTime.parse("2026-11-01T01:35")
        val target = Instant.parse("2026-11-01T06:30:00Z")
        val reminder = ScheduleStore.Entry("p", false, "2026-11-01T01:30", "synthetic", pinnedInstant = target)
        val first = clock.atZone(ny).withEarlierOffsetAtOverlap()
        val second = clock.atZone(ny).withLaterOffsetAtOverlap()
        assertFalse("the first 01:35 precedes the pinned instant", Occasions.rings(reminder, reminder.occasion, first))
        assertTrue("the second 01:35 is after the pinned instant", Occasions.rings(reminder, reminder.occasion, second))
    }

    @Test fun aDailyTaskIsNotAskedTwiceForOneOccasion() {
        val task = ScheduleStore.Entry("d", true, "17:58", "x")
        assertEquals("2026-12-27T17:58", Occasions.next(task, now))
        assertTrue(rings(task, "2026-12-26T17:58"))
        assertFalse("early", rings(task, "2026-12-27T17:58"))
        val ran = task.copy(lastRun = "2026-12-26T17:58")
        assertFalse(rings(ran, "2026-12-26T17:58"))
        assertFalse("An unplanned retry is not an occasion", rings(ran, "2026-12-26T18:13", now.plusMinutes(15)))
        assertTrue("its recorded retry is another occasion", rings(ran.copy(retryAt = "2026-12-26T18:13"),
            "2026-12-26T18:13", now.plusMinutes(15)))
        assertTrue("a run under a wrong clock proves nothing", rings(task.copy(lastRun = "2030-01-01T09:00"),
            "2026-12-26T17:58"))
    }

    @Test fun pinnedInstantAndRepeatingScheduleCannotCoexistInAnyEntryState() {
        val target = java.time.Instant.parse("2026-12-26T15:58:00Z")
        for (enabled in listOf(true, false)) for (awaiting in listOf(true, false)) {
            assertTrue(runCatching { series.copy(pinnedInstant = target, enabled = enabled, awaitingActivation =
                awaiting) }.isFailure)
            assertTrue(runCatching { series.copy(repeat = "", anchor = "", pinnedInstant = target, enabled = enabled,
                awaitingActivation = awaiting) }.isSuccess)
        }
    }

}
