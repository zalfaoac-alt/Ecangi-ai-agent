package org.ecangi.agent.iaaa.promises

import org.ecangi.agent.iaaa.promises.CommitmentFixtures.NOW
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.TODAY
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.at
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.row
import org.ecangi.agent.iaaa.promises.CommitmentFixtures.with
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CommitmentBriefingTest {
    @Test fun oncePerDayFromHisHourOn() {
        val state = CommitmentState()
        assertFalse(CommitmentBriefing.due(state, at("2026-12-24T07:59")))
        assertTrue(CommitmentBriefing.due(state, at("2026-12-24T08:00")))
        assertTrue("a phone that was off", CommitmentBriefing.due(state, at("2026-12-24T22:00")))
        assertFalse(CommitmentBriefing.due(state.copy(briefedOn = "2026-12-24"), at("2026-12-24T22:00")))
        assertTrue(CommitmentBriefing.due(state.copy(briefedOn = "2026-12-24"), at("2026-12-25T08:01")))
        val off = state.copy(settings = state.settings.copy(briefing = false))
        assertFalse(CommitmentBriefing.due(off, NOW))
    }

    @Test fun everythingHasItsPlaceAndAGapIsNamed() {
        val rows = listOf(row("late", due = TODAY.minusDays(1)), row("today", due = TODAY),
            row("soon", due = TODAY.plusDays(7)), row("far", due = TODAY.plusDays(8)),
            row("silent", PromiseKind.OWED_TO_OWNER), row("held").with { it.copy(needs = setOf("late")) },
            row("doubt").copy(needsReview = true))
        val state = CommitmentState().report(CommitmentSource.GMAIL, SourceOutcome.FAILED, NOW)
            .report(CommitmentSource.CHATS, SourceOutcome.OK, NOW)
        val value = CommitmentBriefing.of(rows, emptyList(), state, NOW)
        fun ids(list: List<PromiseRecord>) = list.map { it.id }
        assertEquals(listOf("late"), ids(value.late))
        assertEquals(listOf("today"), ids(value.today))
        assertEquals(listOf("soon"), ids(value.soon))
        assertEquals(listOf("silent"), ids(value.waiting))
        assertEquals(listOf("held"), ids(value.blocked))
        assertEquals(listOf("doubt"), ids(value.review))
        assertEquals(3, value.first.size)
        assertEquals(setOf(CommitmentSource.GMAIL), value.unchecked)
        assertFalse(value.empty)
        assertTrue(CommitmentBriefing.of(emptyList(), emptyList(), CommitmentState(), NOW).empty)
    }
}
