package org.ecangi.agent.iaaa.predictive

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.creative.InMemoryFeedbackStore
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.time.LocalDate

class PredictiveEngineTest {
    private val now = Instant.parse("2026-12-22T12:00:00Z")
    private val today = LocalDate.parse("2026-12-22")
    private fun signal(id: String, kind: SignalKind = SignalKind.OWNER_COMMITMENT,
                       day: Long = 1, relevance: Int = 80) =
        Signal(id, kind, "Document $id", today.plusDays(day), now.minusSeconds(60), relevance,
            if (kind == SignalKind.OPPORTUNITY) listOf(
                SignalEvidence("ref:$id", "Document $id", now.minusSeconds(60), EvidenceKind.VERIFIED_SOURCE),
                SignalEvidence("memory:$id", "Confirmed role", now.minusSeconds(60), EvidenceKind.CONFIRMED_CONTEXT))
            else listOf(SignalEvidence("ref:$id", "Document $id", now.minusSeconds(60), EvidenceKind.RECORDED)))

    @Test fun rejectsMissingEvidenceFutureObservationInvalidRelevanceAndExpiredOpportunity() = runBlocking {
        val items = listOf(signal("missing").copy(evidence = emptyList()),
            signal("future").copy(observedAt = now.plusSeconds(1)),
            signal("invalid", relevance = 101), signal("expired", SignalKind.OPPORTUNITY, -1),
            signal("forged").copy(evidence = listOf(SignalEvidence("ref", "quote", now.plusSeconds(1), EvidenceKind.RECORDED))))
        assertTrue(PredictiveEngine(InMemoryFeedbackStore()).recommend(items, today, now).isEmpty())
    }

    @Test fun opportunityWithoutBothSourceAndConfirmedContextIsNotARecommendation() = runBlocking {
        val a = signal("a", SignalKind.OPPORTUNITY)
        val incomplete = a.copy(evidence = a.evidence.take(1))
        assertTrue(PredictiveEngine(InMemoryFeedbackStore()).recommend(listOf(incomplete), today, now).isEmpty())
        assertEquals(Confidence.SOURCE_BACKED,
            PredictiveEngine(InMemoryFeedbackStore()).recommend(listOf(a), today, now).single().confidence)
    }

    @Test fun overdueObligationIsAReviewNotAClaimOfFailure() = runBlocking {
        val result = PredictiveEngine(InMemoryFeedbackStore()).recommend(listOf(signal("a", day = -2)), today, now).single()
        assertEquals(PredictionKind.OVERDUE_REVIEW, result.kind)
        assertEquals(listOf("ref:a"), result.evidence.map { it.ref })
        assertEquals(Confidence.RECORDED_ONLY, result.confidence)
        assertEquals(Urgency.OVERDUE, result.urgency)
    }

    @Test fun relatesCloseDeadlinesWithoutClaimingCausation() = runBlocking {
        val records = listOf(signal("a"), signal("b", SignalKind.OPPORTUNITY, 2), signal("c", SignalKind.OPPORTUNITY, 9))
        val result = PredictiveEngine(InMemoryFeedbackStore()).recommend(records, today, now)
        val relationship = result.single { it.kind == PredictionKind.DEADLINE_OVERLAP }
        assertEquals(setOf("ref:a", "ref:b", "memory:b"), relationship.evidence.map { it.ref }.toSet())
        assertEquals(Confidence.HYPOTHESIS, relationship.confidence)
        assertEquals(today.plusDays(1), relationship.due)
    }

    @Test fun explicitFeedbackLearnsAndDismissesExactVersionOnly() = runBlocking {
        val feedback = InMemoryFeedbackStore()
        val engine = PredictiveEngine(feedback)
        val a = signal("a")
        val b = signal("b")
        val start = engine.recommend(listOf(a, b), today, now)
        val second = start.last()
        engine.respond(second, Feedback.USEFUL)
        assertEquals(second.id, engine.recommend(listOf(a,b),today,now).first().id)
        engine.respond(second, Feedback.DISMISS)
        assertFalse(engine.recommend(listOf(a,b),today,now).any { it.id == second.id })
        val changed = listOf(a.copy(due = today.plusDays(2)), b.copy(due = today.plusDays(2)))
        assertEquals(2, engine.recommend(changed, today, now).size)
    }

    @Test fun stableIdentityDoesNotDependOnScanTimeAndConflictingDuplicateIsRejected() = runBlocking {
        val engine = PredictiveEngine(InMemoryFeedbackStore())
        val a = signal("a")
        val first = engine.recommend(listOf(a,a),today,now).single()
        val second = engine.recommend(listOf(a.copy(observedAt = now)),today,now).single()
        assertEquals(first.id, second.id)
        assertTrue(engine.recommend(listOf(a, a.copy(title = "Contradiction")),today,now).isEmpty())
    }

    @Test fun cancellationCannotPublishPartialResults() = runBlocking {
        val engine = PredictiveEngine(InMemoryFeedbackStore())
        var checks = 0
        val result = runCatching { engine.recommend(listOf(signal("a"), signal("b")),today,now) { ++checks < 3 } }
        assertTrue(result.exceptionOrNull() is kotlinx.coroutines.CancellationException)
    }
}
