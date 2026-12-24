package org.ecangi.agent.iaaa.cognitive

import org.ecangi.agent.iaaa.schedule.ScheduleStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class SituationMoreTest {
    private val zone = ZoneId.of("Asia/Beirut")
    private fun at(hour: Int) = ZonedDateTime.of(2026, 12, 11, hour, 0, 0, 0, zone)
    private val friday = at(9).withMinute(30)

    private fun entry(id: String, daily: Boolean, time: String, days: String = "", enabled: Boolean = true) =
        ScheduleStore.Entry(id, daily, time, "text$id", enabled = enabled, days = days)

    @Test fun partOfDayFollowsTheHour() {
        assertTrue(Situation.compose(at(5), emptyList(), emptyList()).contains("Friday morning"))
        assertTrue(Situation.compose(at(11), emptyList(), emptyList()).contains("Friday morning"))
        assertTrue(Situation.compose(at(12), emptyList(), emptyList()).contains("Friday afternoon"))
        assertTrue(Situation.compose(at(16), emptyList(), emptyList()).contains("Friday afternoon"))
        assertTrue(Situation.compose(at(17), emptyList(), emptyList()).contains("Friday evening"))
        assertTrue(Situation.compose(at(21), emptyList(), emptyList()).contains("Friday evening"))
        assertTrue(Situation.compose(at(22), emptyList(), emptyList()).contains("Friday night"))
        assertTrue(Situation.compose(at(4), emptyList(), emptyList()).contains("Friday night"))
    }

    @Test fun onlyTheFirstThreeEventsAndProjectsAreListed() {
        val start = friday.plusHours(1).toInstant().toEpochMilli()
        val events = (1..5).map { Situation.Event("Event$it", start, "") }
        val note = Situation.compose(friday, events, listOf("A", "B", "C", "D"))
        assertTrue(note, note.contains("Event3"))
        assertFalse(note, note.contains("Event4"))
        assertTrue(note, note.contains("Projects he is working on: A, B, C."))
        assertFalse(note, note.contains("D"))
    }

    @Test fun longTitlesAndPlacesAreCut() {
        val start = friday.plusHours(1).toInstant().toEpochMilli()
        val note = Situation.compose(friday, listOf(Situation.Event("t".repeat(200), start, "p".repeat(200))),
            listOf("q".repeat(200)))
        assertTrue(note.contains("t".repeat(80)))
        assertFalse(note.contains("t".repeat(81)))
        assertTrue(note.contains("p".repeat(60)))
        assertFalse(note.contains("p".repeat(61)))
        assertFalse(note.contains("q".repeat(61)))
    }

    @Test fun anEmptySituationStillCarriesTheClosingRule() {
        val note = Situation.compose(friday, emptyList(), emptyList())
        assertTrue(note.startsWith("Owner's situation now"))
        assertFalse(note.contains("Next for him"))
        assertTrue(note.endsWith("never recite it."))
    }

    @Test fun aDailyReminderWithoutDaysRunsTomorrowWhenTodaysTimePassed() {
        val up = Situation.upcoming(listOf(entry("1", true, "07:00")), friday)
        assertEquals(1, up.size)
        val expected = friday.toLocalDate().plusDays(1).atTime(7, 0).atZone(zone).toInstant().toEpochMilli()
        assertEquals(expected, up.single().start)
        assertEquals("text1", up.single().title)
        assertEquals("", up.single().place)
    }

    @Test fun aDailyReminderOnGivenDaysIsKeptOnlyWhenInsideTheHorizon() {
        val today = Situation.upcoming(listOf(entry("1", true, "21:00", days = "5")), friday)
        assertEquals(1, today.size)
        val laterDay = Situation.upcoming(listOf(entry("2", true, "21:00", days = "7")), friday)
        assertTrue(laterDay.isEmpty())
        val passedThisWeek = Situation.upcoming(listOf(entry("3", true, "08:00", days = "5")), friday)
        assertTrue(passedThisWeek.isEmpty())
    }

    @Test fun badTimesAndDisabledEntriesAreIgnored() {
        val entries = listOf(entry("1", true, "not a time"), entry("2", false, "garbage"),
            entry("3", true, "21:00", enabled = false), entry("4", false, "2026-12-11T10:00"))
        val up = Situation.upcoming(entries, friday)
        assertEquals(listOf("text4"), up.map { it.title })
    }

    @Test fun upcomingIsSortedByStartTime() {
        val entries = listOf(entry("1", false, "2026-12-11T20:00"), entry("2", false, "2026-12-11T10:00"),
            entry("3", false, "2026-12-11T15:30"))
        assertEquals(listOf("text2", "text3", "text1"), Situation.upcoming(entries, friday).map { it.title })
        assertEquals(3, Situation.MAX_EVENTS)
        assertEquals(24L, Situation.HORIZON_HOURS)
    }
}
