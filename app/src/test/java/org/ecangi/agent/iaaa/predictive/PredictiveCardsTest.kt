package org.ecangi.agent.iaaa.predictive

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.creative.InMemoryFeedbackStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate

class PredictiveCardsTest {
    private val now = Instant.parse("2026-12-22T12:00:00Z")
    private val today = LocalDate.parse("2026-12-22")
    private fun signal(id: String, kind: SignalKind = SignalKind.OWNER_COMMITMENT,
                       day: Long = 1, relevance: Int = 80) =
        Signal(id, kind, "Document $id", today.plusDays(day), now.minusSeconds(60), relevance,
            if (kind == SignalKind.OPPORTUNITY) listOf(
                SignalEvidence("ref:$id", "Document $id", now.minusSeconds(60), EvidenceKind.VERIFIED_SOURCE),
                SignalEvidence("memory:$id", "Confirmed role", now.minusSeconds(60), EvidenceKind.CONFIRMED_CONTEXT))
            else listOf(SignalEvidence("ref:$id", "Document $id", now.minusSeconds(60), EvidenceKind.RECORDED)))

    @Test fun urgencyFollowsTheRecordedDateAndACounterpartyPromiseIsAFollowUp() = runBlocking {
        val days = listOf(-1L, 0L, 2L, 3L, 7L, 8L, 30L)
        val rows = days.map { signal("d$it", SignalKind.COUNTERPARTY_COMMITMENT, it) }
        val cards = PredictiveEngine(InMemoryFeedbackStore()).recommend(rows, today, now)
        assertTrue(cards.all { it.kind == PredictionKind.FOLLOW_UP })
        assertEquals(listOf(Urgency.OVERDUE, Urgency.IMMINENT, Urgency.IMMINENT, Urgency.SOON, Urgency.SOON,
            Urgency.LATER, Urgency.LATER), cards.sortedBy { it.due }.map { it.urgency })
    }

    @Test fun overlapPrefersTheClosestDayThenTheMoreRelevantOpportunity() = runBlocking {
        val duty = signal("duty", day = 5, relevance = 60)
        val rows = listOf(duty, signal("near", SignalKind.OPPORTUNITY, 5, 40),
            signal("nearer-fit", SignalKind.OPPORTUNITY, 5, 70), signal("next-day", SignalKind.OPPORTUNITY, 6, 99))
        val overlap = PredictiveEngine(InMemoryFeedbackStore()).recommend(rows, today, now)
            .single { it.kind == PredictionKind.DEADLINE_OVERLAP }
        assertEquals(listOf("Document duty", "Document nearer-fit"), overlap.titles)
        assertEquals(60, overlap.relevance)
    }
}
