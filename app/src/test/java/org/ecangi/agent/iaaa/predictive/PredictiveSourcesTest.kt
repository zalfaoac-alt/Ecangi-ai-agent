package org.ecangi.agent.iaaa.predictive

import org.ecangi.agent.iaaa.promises.*
import org.ecangi.agent.iaaa.radar.*
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class PredictiveSourcesTest {
    private val now = Instant.parse("2026-12-22T12:00:00Z")
    private val due = LocalDate.parse("2026-12-24")
    private val zone = ZoneId.of("Asia/Beirut")
    private val record = PromiseRecord("id", PromiseKind.OWED_BY_OWNER, "A", "a@example.com", "Send draft",
        due, "thread_1", "message_1", "I will send the draft on December 24.", now.minusSeconds(1).toEpochMilli(),
        sourceAccount = "a".repeat(64), evidenceDate = due)

    @Test fun onlyGroundedOpenAccountBoundCommitmentIsProjected() {
        val rows = listOf(record, record.copy(id = "review", needsReview = true),
            record.copy(id = "done", status = PromiseStatus.DONE), record.copy(id = "dismissed", status = PromiseStatus.DISMISSED),
            record.copy(id = "legacy", sourceAccount = null), record.copy(id = "unsupported", evidenceDate = null),
            record.copy(id = "noDate", due = null))
        val signal = PredictiveSources.promises(rows, now).single()
        assertEquals(due, signal.due)
        assertEquals(record.evidenceQuote, signal.evidence.single().quote)
        assertEquals(EvidenceKind.RECORDED, signal.evidence.single().kind)
        assertTrue(signal.evidence.single().ref.contains(record.sourceMessageId))
    }

    private val notice = OpportunityNotice("reliefweb", "123", NoticeCategory.VERIFIED_VACANCY, "Supply chain coordinator",
        "Lebanon", now.minusSeconds(60), now.plusSeconds(86400), Audience.INDIVIDUAL, null, null,
        NoticeOrigin.STRUCTURED_OFFICIAL)
    private val evidence = EvidenceReference("reliefweb", "receipt", "https://reliefweb.int/job/123",
        notice.title, now, true)
    private val opportunity = OpportunityRecord(notice, Verification.CONFIRMED, setOf(evidence), now)
    private val profile = ConfirmedProfile("profile-rev", listOf(ConfirmedFact("1", notice.title, "memory:1")))
    private val config = RadarConfig("Lebanon", "test", false, false, true)
    private fun state(row: OpportunityRecord = opportunity, at: Instant? = now) =
        RadarState(config = config, records = listOf(row), lastScanAt = at)

    @Test fun radarReusesActualRelevanceAndIncludesBothSourceAndConfirmedMemory() {
        val items = PredictiveSources.radar(state(), profile, "provider", now, zone)
        val signal = items.single()
        assertTrue(signal.relevance > 0)
        assertEquals(setOf(EvidenceKind.VERIFIED_SOURCE, EvidenceKind.CONFIRMED_CONTEXT), signal.evidence.map { it.kind }.toSet())
        assertEquals(notice.title, signal.evidence.first { it.kind == EvidenceKind.VERIFIED_SOURCE }.quote)
        assertEquals("memory:1", signal.evidence.first { it.kind == EvidenceKind.CONFIRMED_CONTEXT }.ref)
    }

    @Test fun staleUnverifiedUnrelatedAndExpiredNotShown() {
        assertTrue(PredictiveSources.radar(state(at = now.minusSeconds(1)), profile, "provider", now, zone).isEmpty())
        assertTrue(PredictiveSources.radar(state(opportunity.copy(verification = Verification.PARTIAL)), profile, "provider", now, zone).isEmpty())
        assertTrue(PredictiveSources.radar(state(), profile.copy(facts = listOf(ConfirmedFact("1", "Musician", "memory:1"))),
            "provider", now, zone).isEmpty())
        assertTrue(PredictiveSources.radar(state(opportunity.copy(notice = notice.copy(deadline = now))),
            profile, "provider", now, zone).isEmpty())
        assertTrue(PredictiveSources.radar(state().copy(config = config.copy(approved = false)),profile,"provider",now,zone).isEmpty())
        assertTrue(PredictiveSources.radar(state(opportunity.copy(decision = OwnerDecision.APPLIED)),profile,"provider",now,zone).isEmpty())
    }
}
