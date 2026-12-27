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
}
