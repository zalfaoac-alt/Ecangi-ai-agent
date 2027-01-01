package org.ecangi.agent.iaaa.schedule

import org.ecangi.agent.cleanv2.speaking
import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReminderDeliveryTest {
    private val now = LocalDateTime.parse("2027-01-04T09:00:20")
    private val once = ScheduleStore.Entry("a", false, "2027-01-04T09:00", "x")
    private val daily = once.copy(repeat = "FREQ=DAILY", anchor = "2027-01-04T09:00")

    @Test fun aLateReminderSaysWhenItWasDue() = speaking("ar") {
        val due = LocalDateTime.parse("2027-01-04T09:00")
        assertEquals("تذكير", ReminderDelivery.title(due, due.plusMinutes(4)))
        assertTrue(ReminderDelivery.title(due, due.plusMinutes(5)).startsWith("تذكير متأخر، كان موعده"))
        assertEquals("تذكير", ReminderDelivery.title(null, due))
    }

    @Test fun aPinnedNotificationDisplaysTheExactInstantEvenInAnOverlappingHour() {
        val zone = java.time.ZoneId.of("America/New_York")
        val pinned = java.time.Instant.parse("2026-11-01T06:30:00Z")
        val entry = once.copy(time = "2026-11-01T01:30", pinnedInstant = pinned)
        assertEquals(pinned.toEpochMilli(), ReminderDelivery.noticeTime(entry, zone))
        speaking("ar") {
            val earlyOccurrence = entry.copy(time = "2026-11-01T01:40",
                pinnedInstant = java.time.Instant.parse("2026-11-01T05:40:00Z"))
            val secondOccurrence = java.time.Instant.parse("2026-11-01T06:35:00Z").atZone(zone)
            assertTrue(ReminderDelivery.title(earlyOccurrence, secondOccurrence).startsWith("تذكير متأخر"))
        }
    }

    @Test fun aSingleReminderEndsAndARepeatingOneGoesOn() {
        assertFalse(ReminderDelivery.settled(once, ReminderDelivery.POSTED, now).enabled)
        val next = ReminderDelivery.settled(daily, ReminderDelivery.POSTED, now)
        assertTrue(next.enabled)
        assertEquals("2027-01-05T09:00", next.time)
        assertEquals("what rang can be postponed", daily.time, next.offer)
        assertEquals("the series keeps its first hour", daily.anchor, next.anchor)
        assertEquals("notification_post_requested", next.lastStatus)
    }

    @Test fun daysWithThePhoneOffBringOneReminderNotAHeap() {
        assertEquals("2027-01-10T09:00", ReminderDelivery.settled(daily, ReminderDelivery.POSTED, now.plusDays(5)).time)
    }

    @Test fun aRuleThatEndedSwitchesTheReminderOff() {
        val last = daily.copy(repeat = "FREQ=DAILY;COUNT=1")
        assertFalse(ReminderDelivery.settled(last, ReminderDelivery.POSTED, now).enabled)
    }

    @Test fun aRefusalIsKeptAsMissedAlsoForARepeatingOne() {
        val refused = ReminderDelivery.settled(daily, "NOTIFICATIONS_DISABLED", now)
        assertTrue(refused.missed && refused.enabled)
        assertEquals("not_shown", refused.lastStatus)
        assertEquals("NOTIFICATIONS_DISABLED", refused.lastResult)
        assertEquals("notification_failed",
            ReminderDelivery.settled(once, "NOTIFICATION_POST_FAILED:X", now).lastStatus)
    }
}
