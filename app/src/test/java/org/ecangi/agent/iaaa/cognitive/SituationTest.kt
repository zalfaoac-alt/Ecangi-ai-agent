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
        val note = Situation.compose(now, listOf(Situation.Event("Meeting with Acme", meeting, "Beirut office")), listOf("Eagle", "Pharmacy"))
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
}
