package org.ecangi.agent.iaaa.promises

import org.ecangi.agent.iaaa.promises.CommitmentFixtures.NOW
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.TODAY
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.row
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.with
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalTime

class CommitmentConflictsTest {
    private fun at(id: String, hour: Int, day: Long = 1) = row(id, due = TODAY.plusDays(day)).with {
        it.copy(timing = it.timing.copy(time = LocalTime.of(hour, 0)))
    }

    private fun kinds(rows: List<PromiseRecord>, calendar: List<CalendarSlot> = emptyList()) =
        CommitmentConflicts.find(rows, calendar, NOW).map { it.kind }

    @Test fun twoThingsInOneHourAndACrowdedDay() {
        assertEquals(listOf(CommitmentConflicts.Kind.SAME_HOUR),
            kinds(listOf(at("a1", 9), at("b2", 9), at("c3", 9, 2))))
        assertEquals(listOf(CommitmentConflicts.Kind.CROWDED_DAY),
            kinds(listOf(at("a1", 9), at("b2", 11), at("c3", 14))))
        assertTrue(kinds(listOf(at("a1", 9), at("b2", 11))).isEmpty())
    }

    @Test fun theCalendarClashesOnlyInsideTheEvent() {
        val meeting = CalendarSlot("Dentist", TODAY.plusDays(1), LocalTime.of(9, 0), LocalTime.of(10, 0))
        val found = CommitmentConflicts.find(listOf(at("a1", 9)), listOf(meeting), NOW).single()
        assertEquals("Dentist", found.event)
        assertEquals(CommitmentConflicts.Advice.RESCHEDULE, found.advice)
        assertTrue(kinds(listOf(at("a1", 10)), listOf(meeting)).isEmpty())
        assertTrue(kinds(listOf(at("a1", 9)), listOf(meeting.copy(from = null))).isEmpty())
        assertEquals(1, kinds(listOf(at("a1", 23)), listOf(meeting.copy(to = null))).size)
    }

    @Test fun aNeedThatComesTooLateOrFellThrough() {
        val need = row("b2", PromiseKind.OWED_TO_OWNER, TODAY.plusDays(5))
        val mine = row("a1", due = TODAY.plusDays(2)).with { it.copy(needs = setOf("b2")) }
        assertEquals(listOf(CommitmentConflicts.Kind.NEEDED_LATER), kinds(listOf(mine, need)))
        val off = need.copy(status = PromiseStatus.DISMISSED).with { it.copy(stage = CommitmentStage.CANCELLED) }
        assertEquals(listOf(CommitmentConflicts.Kind.BROKEN_NEED), kinds(listOf(mine, off)))
    }

    @Test fun theSamePromiseToTwoPeopleAndNothingFromUnconfirmedOnes() {
        val first = row("a1", due = TODAY.plusDays(1)).copy(what = "I will lend you the car.")
        val second = first.copy(id = "b2", counterpartyAddress = "sam@example.test", due = TODAY.plusDays(3))
        assertEquals(listOf(CommitmentConflicts.Kind.DOUBLE_PROMISE), kinds(listOf(first, second)))
        assertTrue(kinds(listOf(first, second.copy(needsReview = true))).isEmpty())
        assertTrue(kinds(listOf(first, second.copy(counterpartyAddress = "DANA@example.test"))).isEmpty())
    }

    @Test fun everyKindHasAdviceAndAStableKey() {
        val rows = listOf(at("a1", 9), at("b2", 9))
        val advice = CommitmentConflicts.Kind.entries.map { CommitmentConflicts.Conflict(it, rows).advice }
        assertEquals(CommitmentConflicts.Kind.entries.size, advice.toSet().size)
        val conflict = CommitmentConflicts.Conflict(CommitmentConflicts.Kind.SAME_HOUR, rows)
        assertEquals(conflict.key, conflict.copy(rows = rows.reversed()).key)
        assertNotEquals(conflict.key, conflict.copy(rows = listOf(at("a1", 9, 2), at("b2", 9, 2))).key)
    }
}
