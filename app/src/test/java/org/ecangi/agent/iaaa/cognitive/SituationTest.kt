package org.ecangi.agent.iaaa.cognitive

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class SituationTest {
    private val zone = ZoneId.of("Asia/Beirut")
    private val now = ZonedDateTime.of(2026, 12, 11, 9, 30, 0, 0, zone)   // Friday morning

    @Test fun theNoteSaysTheDayTheNextMeetingAndHisProjects() {
        val meeting = now.plusHours(2).toInstant().toEpochMilli()
        val note = Situation.compose(now, listOf(Situation.Event("Meeting with Acme", meeting, "Beirut office")),
            listOf("Eagle", "Pharmacy"))
        assertTrue(note, note.contains("Friday morning"))
        assertTrue(note, note.contains("Meeting with Acme today 11:30 at Beirut office"))
        assertTrue(note, note.contains("Projects he is working on: Eagle, Pharmacy"))
        assertTrue(note, note.contains("never recite it"))
    }

    @Test fun emptyPartsAreLeftOutAndTomorrowIsNamed() {
        val tomorrow = now.plusHours(20).toInstant().toEpochMilli()
        val note = Situation.compose(now, listOf(Situation.Event("Dentist", tomorrow, "")), emptyList())
        assertTrue(note, note.contains("Dentist tomorrow 05:30"))
        assertFalse(note.contains("Projects"))
        assertFalse(note.contains(" at "))
    }

    /** Owner's test, Dec 11 2026: he uses Eagle's reminders, not a calendar; they are his agenda. */
    @Test fun hisOwnEagleRemindersAreHisAgenda() {
        val entries = listOf(
            org.ecangi.agent.iaaa.schedule.ScheduleStore.Entry("1", false, "2026-12-12T09:00", "Meeting with Sami"),
            org.ecangi.agent.iaaa.schedule.ScheduleStore.Entry("2", false, "2026-12-20T10:00", "Too far"),
            org.ecangi.agent.iaaa.schedule.ScheduleStore.Entry("3", false, "2026-12-11T08:00", "Already past"),
            org.ecangi.agent.iaaa.schedule.ScheduleStore.Entry("4", true, "21:00", "Evening walk"),
            org.ecangi.agent.iaaa.schedule.ScheduleStore.Entry("5", false, "2026-12-11T12:00", "Disabled",
            enabled = false))
        val up = Situation.upcoming(entries, now)
        assertTrue(up.map { it.title } == listOf("Evening walk", "Meeting with Sami"))
        assertTrue(Situation.compose(now, up, emptyList()).contains("Meeting with Sami tomorrow 09:00"))
    }

    /**
     * Beirut is two or three hours ahead of UTC: a day-long event used to be told with a clock time, and a
     * running one as tomorrow.
     */
    @Test fun whatIsGoingOnAndWhatLastsAllDayIsSaidRightly() {
        val zone = java.time.ZoneId.of("Asia/Beirut")
        val at = java.time.ZonedDateTime.of(2026, 12, 11, 10, 0, 0, 0, zone)
        fun ms(z: java.time.ZonedDateTime) = z.toInstant().toEpochMilli()
        fun day(d: Int) = java.time.LocalDate.of(2026, 12, d).atStartOfDay(java.time.ZoneOffset.UTC).toInstant()
            .toEpochMilli()
        val course = Situation.Event("Course", ms(at.minusHours(1)), "", ms(at.plusHours(1)))
        val trip = Situation.Event("Trip", ms(at.minusDays(2)), "", ms(at.plusDays(1)))
        val feast = Situation.Event("Feast", day(11), "", day(12), allDay = true)
        val fair = Situation.Event("Fair", day(12), "", day(13), allDay = true)
        val over = Situation.Event("Over", day(10), "", day(11), allDay = true)
        val meeting = Situation.Event("Meeting", ms(at.plusHours(3)), "", ms(at.plusHours(4)))
        fun note(vararg e: Situation.Event) = Situation.compose(at, Situation.next(e.toList(), at), emptyList())
        assertTrue(note(course), "Course now, since 09:00" in note(course))
        assertTrue(note(trip), "Trip now, since 2026-12-09" in note(trip))
        assertTrue(note(feast), "Feast today, all day" in note(feast))
        assertTrue(note(fair), "Fair tomorrow, all day" in note(fair))
        assertFalse("yesterday's day is over", "Over" in note(over, meeting))
        val full = note(feast, fair, feast.copy(title = "Third"), meeting)
        assertTrue("day-long events never hide the meeting: $full", "Meeting today 13:00" in full)
    }
}
