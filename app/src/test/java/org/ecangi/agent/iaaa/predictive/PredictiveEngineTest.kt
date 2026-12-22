package org.ecangi.agent.iaaa.predictive

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.creative.FeedbackStore
import org.ecangi.agent.iaaa.creative.InMemoryFeedbackStore
import org.ecangi.agent.iaaa.creative.OwnerFeedback
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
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
            signal("forged").copy(evidence = listOf(
                SignalEvidence("ref", "quote", now.plusSeconds(1), EvidenceKind.RECORDED))))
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
        val result = PredictiveEngine(InMemoryFeedbackStore())
            .recommend(listOf(signal("a", day = -2)), today, now).single()
        assertEquals(PredictionKind.OVERDUE_REVIEW, result.kind)
        assertEquals(listOf("ref:a"), result.evidence.map { it.ref })
        assertEquals(Confidence.RECORDED_ONLY, result.confidence)
        assertEquals(Urgency.OVERDUE, result.urgency)
    }

    @Test fun relatesCloseDeadlinesWithoutClaimingCausation() = runBlocking {
        val records = listOf(signal("a"), signal("b", SignalKind.OPPORTUNITY, 2),
            signal("c", SignalKind.OPPORTUNITY, 9))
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

    private suspend fun urgentSurvivesOverdue(count: Int) {
        val engine = PredictiveEngine(InMemoryFeedbackStore())
        val overdue = List(count) { index -> signal("old-$index", day = -(index + 1).toLong()) }
        val duty = signal("today", day = 0)
        val opportunity = signal("tomorrow", SignalKind.OPPORTUNITY, 1)
        val batch = engine.review(overdue + listOf(duty, opportunity), today, now)
        val visible = batch.cards
        assertTrue("today hidden with $count overdue", visible.any {
            it.kind == PredictionKind.UPCOMING_REVIEW && it.titles == listOf(duty.title) })
        assertTrue("tomorrow hidden with $count overdue", visible.any {
            it.kind == PredictionKind.OPPORTUNITY_REVIEW && it.titles == listOf(opportunity.title) })
        assertTrue("overlap hidden with $count overdue", visible.any { it.kind == PredictionKind.DEADLINE_OVERLAP })
        assertEquals((1..5).map { today.minusDays(it.toLong()) },
            visible.filter { it.urgency == Urgency.OVERDUE }.map { it.due })
        assertEquals(count - 5, batch.hiddenOverdue)
        assertEquals(0, batch.hiddenUpcoming)
        val alerts = PredictiveScanPolicy.newAlerts(batch.alertIds, emptySet())
        assertEquals(count + 3, alerts.size) // includes the individually hidden overdue items and overlap
        assertTrue(visible.filter { it.urgency != Urgency.OVERDUE }.all { it.id in alerts })
    }

    @Test fun nineteenOverdueNeverHideTodayOrTomorrow() = runBlocking { urgentSurvivesOverdue(19) }
    @Test fun twentyOverdueNeverHideTodayOrTomorrow() = runBlocking { urgentSurvivesOverdue(20) }
    @Test fun fortyOverdueNeverHideTodayOrTomorrow() = runBlocking { urgentSurvivesOverdue(40) }
    @Test fun oneHundredOverdueNeverHideTodayOrTomorrow() = runBlocking { urgentSurvivesOverdue(100) }

    @Test fun displayOverflowNeverSilentlyDropsUpcomingOrCapsAlertEligibility() = runBlocking {
        val engine = PredictiveEngine(InMemoryFeedbackStore())
        val upcoming = List(45) { signal("up-$it", day = 0) }
        val overdue = List(100) { signal("old-$it", day = -1) }
        val batch = engine.review(upcoming + overdue, today, now)
        assertEquals(20, batch.cards.size)
        assertTrue(batch.cards.all { it.urgency == Urgency.IMMINENT })
        assertEquals(25, batch.hiddenUpcoming)
        assertEquals(100, batch.hiddenOverdue)
        assertEquals(145, batch.alertIds.size)
    }

    @Test fun everyIncompleteOrOutOfRangeSignalIsRefused() = runBlocking {
        val good = signal("a")
        val proof = good.evidence.single()
        val refused = listOf(good.copy(id = " "), good.copy(title = " "), good.copy(relevance = -1),
            good.copy(due = today.plusDays(31)), good.copy(evidence = listOf(proof.copy(ref = " "))),
            good.copy(evidence = listOf(proof.copy(quote = " "))),
            signal("b", SignalKind.OPPORTUNITY).let { it.copy(evidence = it.evidence.drop(1)) })
        refused.forEach {
            assertTrue("$it", PredictiveEngine(InMemoryFeedbackStore()).recommend(listOf(it), today, now).isEmpty())
        }
    }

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

    @Test fun aCorruptFeedbackWeightCannotDistortTheOrder() = runBlocking {
        val corrupt = object : FeedbackStore {
            override suspend fun weight(mechanismKey: String, contextKey: String) = Double.NaN
            override suspend fun record(feedback: OwnerFeedback) = Unit
        }
        val cards = PredictiveEngine(corrupt).recommend(listOf(signal("a")), today, now)
        assertEquals(0.0, cards.single().feedbackAdjustment, 0.0)
    }
}
