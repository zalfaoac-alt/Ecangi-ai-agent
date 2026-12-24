package org.ecangi.agent.iaaa.predictive

import org.ecangi.agent.iaaa.promises.CommitmentChannel
import org.ecangi.agent.iaaa.promises.CommitmentOrigin
import org.ecangi.agent.iaaa.promises.CommitmentTrack
import org.ecangi.agent.iaaa.promises.PromiseKind
import org.ecangi.agent.iaaa.promises.PromiseRecord
import org.ecangi.agent.iaaa.promises.PromiseStatus
import org.ecangi.agent.iaaa.radar.Audience
import org.ecangi.agent.iaaa.radar.ConfirmedFact
import org.ecangi.agent.iaaa.radar.ConfirmedProfile
import org.ecangi.agent.iaaa.radar.EvidenceReference
import org.ecangi.agent.iaaa.radar.NoticeCategory
import org.ecangi.agent.iaaa.radar.NoticeOrigin
import org.ecangi.agent.iaaa.radar.OpportunityNotice
import org.ecangi.agent.iaaa.radar.OpportunityRecord
import org.ecangi.agent.iaaa.radar.OwnerDecision
import org.ecangi.agent.iaaa.radar.ProfessionalVerdict
import org.ecangi.agent.iaaa.radar.RadarConfig
import org.ecangi.agent.iaaa.radar.RadarProfessionalAssessment
import org.ecangi.agent.iaaa.radar.RadarSemanticConsent
import org.ecangi.agent.iaaa.radar.RadarSources
import org.ecangi.agent.iaaa.radar.RadarState
import org.ecangi.agent.iaaa.radar.ScanState
import org.ecangi.agent.iaaa.radar.SourceFailure
import org.ecangi.agent.iaaa.radar.SourcePermission
import org.ecangi.agent.iaaa.radar.Verification
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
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
            record.copy(id = "done", status = PromiseStatus.DONE),
            record.copy(id = "dismissed", status = PromiseStatus.DISMISSED),
            record.copy(id = "legacy", sourceAccount = null), record.copy(id = "unsupported", evidenceDate = null),
            record.copy(id = "noDate", due = null))
        val signal = PredictiveSources.promises(rows, now).single()
        assertEquals(due, signal.due)
        assertEquals(record.evidenceQuote, signal.evidence.single().quote)
        assertEquals(EvidenceKind.RECORDED, signal.evidence.single().kind)
        assertTrue(signal.evidence.single().ref.contains(record.sourceMessageId))
    }

    private val notice = OpportunityNotice("reliefweb", "123", NoticeCategory.VERIFIED_VACANCY,
        "Supply chain coordinator", "Lebanon", now.minusSeconds(60), now.plusSeconds(86400),
        Audience.INDIVIDUAL, null, null,
        NoticeOrigin.STRUCTURED_OFFICIAL)
    private val evidence = EvidenceReference("reliefweb", "receipt", "https://reliefweb.int/job/123",
        notice.title, now, true)
    private val opportunity = OpportunityRecord(notice, Verification.CONFIRMED, setOf(evidence), now)
    private val profile = ConfirmedProfile("profile-rev", listOf(ConfirmedFact("1", notice.title, "memory:1")))
    private val config = RadarConfig("Lebanon", "test", false, false, true)
    private fun state(row: OpportunityRecord = opportunity, at: Instant? = now) =
        RadarState(config = config, records = listOf(row), lastScanAt = at, lastScanState = ScanState.COMPLETE)

    @Test fun radarReusesActualRelevanceAndIncludesBothSourceAndConfirmedMemory() {
        val items = PredictiveSources.radar(state(), profile, "provider", now, zone)
        val signal = items.single()
        assertTrue(signal.relevance > 0)
        assertEquals(setOf(EvidenceKind.VERIFIED_SOURCE, EvidenceKind.CONFIRMED_CONTEXT),
            signal.evidence.map { it.kind }.toSet())
        assertEquals(notice.title, signal.evidence.first { it.kind == EvidenceKind.VERIFIED_SOURCE }.quote)
        assertEquals("memory:1", signal.evidence.first { it.kind == EvidenceKind.CONFIRMED_CONTEXT }.ref)
    }

    @Test fun staleUnverifiedUnrelatedAndExpiredNotShown() {
        assertTrue(PredictiveSources.radar(state(at = now.minusSeconds(1)), profile, "provider", now, zone).isEmpty())
        assertTrue(PredictiveSources.radar(state(opportunity.copy(verification = Verification.PARTIAL)),
            profile, "provider", now, zone).isEmpty())
        assertTrue(PredictiveSources.radar(state(),
            profile.copy(facts = listOf(ConfirmedFact("1", "Musician", "memory:1"))), "provider", now, zone).isEmpty())
        assertTrue(PredictiveSources.radar(state(opportunity.copy(notice = notice.copy(deadline = now))),
            profile, "provider", now, zone).isEmpty())
        assertTrue(PredictiveSources.radar(state().copy(config = config.copy(approved = false)),
            profile,"provider",now,zone).isEmpty())
        assertTrue(PredictiveSources.radar(state(opportunity.copy(decision = OwnerDecision.APPLIED)),
            profile,"provider",now,zone).isEmpty())
    }

    private fun shown(row: OpportunityRecord, owner: ConfirmedProfile = profile, settings: RadarConfig = config) =
        PredictiveSources.radar(state(row).copy(config = settings), owner, "provider", now, zone)

    @Test fun counterpartyCommitmentIsAFollowUpAndSecretOrFutureRowsAreRefused() {
        val owed = record.copy(kind = PromiseKind.OWED_TO_OWNER)
        assertEquals(SignalKind.COUNTERPARTY_COMMITMENT, PredictiveSources.promises(listOf(owed), now).single().kind)
        val refused = listOf(record.copy(sourceAccount = "not-an-account"), record.copy(createdAt = -1),
            record.copy(createdAt = now.plusSeconds(5).toEpochMilli()), record.copy(what = " "),
            record.copy(evidenceQuote = "password: hunter2secret"))
        refused.forEach { assertTrue("$it", PredictiveSources.promises(listOf(it), now).isEmpty()) }
    }

    @Test fun opportunityNeedsAnOfficialIdentifiedOpenNotice() {
        val refused = listOf(notice.copy(officialId = null), notice.copy(origin = NoticeOrigin.LEAD),
            notice.copy(deadline = null), notice.copy(category = NoticeCategory.EMERGING_SIGNAL))
        refused.forEach { assertTrue("$it", shown(opportunity.copy(notice = it)).isEmpty()) }
        assertTrue(shown(opportunity.copy(decision = OwnerDecision.REJECTED)).isEmpty())
        assertTrue(shown(opportunity.copy(lastVerified = now.minusSeconds(9))).isEmpty())
        assertEquals(1, shown(opportunity.copy(decision = OwnerDecision.SAVED)).size)
    }

    @Test fun onlyThisScansReceiptFromTheApprovedOfficialAddressSupportsAnOpportunity() {
        val refused = listOf(evidence.copy(verified = false), evidence.copy(observedAt = now.minusSeconds(1)),
            evidence.copy(quote = null), evidence.copy(quote = "Another vacancy"),
            evidence.copy(quote = "${notice.title} password: hunter2secret"),
            evidence.copy(sourceId = "unlisted"), evidence.copy(sourceId = "undp", url = "https://www.undp.org/job"),
            evidence.copy(url = "http://reliefweb.int/job/123"), evidence.copy(url = "https://evil.example/job/123"),
            evidence.copy(url = "https://owner@reliefweb.int/job/123"),
            evidence.copy(url = "https://reliefweb.int:8443/job/123"), evidence.copy(url = "not a url"))
        refused.forEach { assertTrue("$it", shown(opportunity.copy(evidence = setOf(it))).isEmpty()) }
        val port = evidence.copy(url = "https://reliefweb.int:443/job/123")
        val first = shown(opportunity.copy(evidence = setOf(port, evidence))).single()
        assertEquals(evidence.url, first.evidence.first().ref)
    }

    @Test fun approvalPermissionAndOfficialStatusAreAllRequiredOfASource() {
        val approved = RadarSources.policies(true).single { it.id == "reliefweb" }
        assertTrue(PredictiveReceipts.trusted(approved))
        assertFalse(PredictiveReceipts.trusted(approved.copy(approved = false)))
        assertFalse(PredictiveReceipts.trusted(approved.copy(official = false)))
        assertFalse(PredictiveReceipts.trusted(approved.copy(permission = SourcePermission.UNKNOWN)))
    }

    @Test fun anOldOrMissingScanAndAMissingProfileShowNothing() {
        val old = now.minusSeconds(49 * 3600)
        val aged = opportunity.copy(lastVerified = old, evidence = setOf(evidence.copy(observedAt = old)))
        assertTrue(PredictiveSources.radar(state(aged, old), profile, "provider", now, zone).isEmpty())
        assertFalse(PredictiveSources.radarAvailable(state(at = null), now))
        assertFalse(PredictiveSources.radarAvailable(state(at = now.plusSeconds(1)), now))
        assertFalse(PredictiveSources.radarAvailable(state().copy(config = null), now))
        assertTrue(PredictiveSources.radar(state(), null, "provider", now, zone).isEmpty())
    }

    @Test fun confirmedContextMustBeASafeFactWithAReference() {
        assertTrue(shown(opportunity, profile.copy(facts = listOf(ConfirmedFact("1", notice.title, " ")))).isEmpty())
        val twice = profile.copy(facts = listOf(ConfirmedFact("2", notice.title, "memory:2"),
            ConfirmedFact("1", notice.title.uppercase(), "memory:1")))
        assertEquals("memory:1", shown(opportunity, twice).single().evidence.last().ref)
    }

    @Test fun currentProfessionalAssessmentDecidesBeforeTheTitleComparison() {
        val consent = RadarSemanticConsent("provider", profile.revision, setOf("7"))
        val owner = profile.copy(facts = listOf(ConfirmedFact("7", "Logistics planning", "memory:7")))
        val settings = config.copy(semanticConsent = consent)
        val aligned = RadarProfessionalAssessment(consent, notice.title, ProfessionalVerdict.ALIGNED, "7")
        val signal = shown(opportunity.copy(professional = aligned), owner, settings).single()
        assertEquals("memory:7", signal.evidence.last().ref)
        val unrelated = aligned.copy(verdict = ProfessionalVerdict.UNRELATED, factId = null)
        assertTrue(shown(opportunity.copy(professional = unrelated), owner, settings).isEmpty())
    }

    @Test fun aScanThatCouldNotReachItsSourceIsUnavailableNotEmpty() {
        val failed = state(opportunity.copy(lastVerified = now.minusSeconds(86_400)))
            .copy(lastScanState = ScanState.DEGRADED, unavailable = mapOf("reliefweb" to SourceFailure.ACCESS_FAILED))
        assertFalse(PredictiveSources.radarAvailable(failed, now))
    }

    @Test fun aScanWithMoreToReadIsUsedButStatedAsPartial() {
        fun read(state: RadarState) = PredictiveSources.radarRead(state, profile, "provider", now, zone)
        assertEquals(false, read(state())?.partial)
        val more = requireNotNull(read(state().copy(sourcesWithMore = setOf("reliefweb"))))
        assertEquals(1, more.signals.size)
        assertTrue(more.partial)
        assertEquals(true, read(state().copy(lastScanState = ScanState.BUDGET_EXHAUSTED))?.partial)
        assertEquals(null, read(state().copy(unavailable = mapOf("reliefweb" to SourceFailure.ACCESS_FAILED))))
    }

    @Test fun anAssessmentCountsOnlyForTheMainMindTheOwnerApprovedItWith() {
        val mind = "backup:a.example/m#1"
        val consent = RadarSemanticConsent(mind, profile.revision, setOf("7"))
        val owner = profile.copy(facts = listOf(ConfirmedFact("7", "Logistics planning", "memory:7")))
        val row = opportunity.copy(professional =
            RadarProfessionalAssessment(consent, notice.title, ProfessionalVerdict.ALIGNED, "7"))
        val saved = state(row).copy(config = config.copy(semanticConsent = consent))
        assertEquals(1, PredictiveSources.radar(saved, owner, mind, now, zone).size)
        assertTrue(PredictiveSources.radar(saved, owner, "deepseek", now, zone).isEmpty())
    }

    @Test fun aCommitmentFoundInAChatNamesTheChatAsItsSource() {
        val chat = record.copy(track = CommitmentTrack(origin = CommitmentOrigin(CommitmentChannel.CHAT)))
        val refs = PredictiveSources.promises(listOf(record, chat.copy(id = "chat")), now)
            .map { it.evidence.single().ref }
        assertEquals(listOf("gmail:thread_1/message_1", "chat:thread_1/message_1"), refs)
    }
}
