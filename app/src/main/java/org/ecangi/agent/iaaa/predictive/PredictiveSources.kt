package org.ecangi.agent.iaaa.predictive

import org.ecangi.agent.iaaa.governance.OutboundPolicy
import org.ecangi.agent.iaaa.promises.PromiseKind
import org.ecangi.agent.iaaa.promises.PromiseRecord
import org.ecangi.agent.iaaa.promises.PromiseStatus
import org.ecangi.agent.iaaa.radar.*
import java.time.Duration
import java.time.Instant
import java.time.ZoneId

/** Projects existing locally stored records. No acquisition, model calls, or connector operations. */
internal object PredictiveSources {
    private const val COMMITMENT_RELEVANCE = 100
    private const val FRESH_HOURS = 48L

    fun promises(rows: List<PromiseRecord>, now: Instant): List<Signal> = rows.mapNotNull { row ->
        val account = row.sourceAccount ?: return@mapNotNull null
        val due = row.due ?: return@mapNotNull null
        if (row.status != PromiseStatus.OPEN || row.needsReview || row.evidenceDate != due ||
            !account.matches(Regex("[a-f0-9]{64}")) || row.createdAt < 0 ||
            !safe(row.what) || !safe(row.evidenceQuote)) return@mapNotNull null
        val savedAt = Instant.ofEpochMilli(row.createdAt)
        if (savedAt.isAfter(now)) return@mapNotNull null
        val id = PredictiveEngine.digest(listOf("promise", account, row.id))
        val kind = if (row.kind == PromiseKind.OWED_BY_OWNER) SignalKind.OWNER_COMMITMENT
            else SignalKind.COUNTERPARTY_COMMITMENT
        // This is evidence from the stored Promises record, not live proof that it remains outstanding.
        val source = SignalEvidence("gmail:${row.sourceThreadId}/${row.sourceMessageId}", row.evidenceQuote,
            savedAt, EvidenceKind.RECORDED)
        Signal(id, kind, row.what, due, savedAt, COMMITMENT_RELEVANCE, listOf(source))
    }

    fun radar(state: RadarState, profile: ConfirmedProfile?, providerId: String, now: Instant, zone: ZoneId): List<Signal> {
        val verifiedAt = state.lastScanAt ?: return emptyList()
        val config = state.config ?: return emptyList()
        if (!radarAvailable(state, now) || profile == null) return emptyList()
        return RadarRanker.rank(state, profile, now, providerId).mapNotNull { ranked ->
            val record = ranked.record
            if (ranked.disposition == RankDisposition.EXCLUDED || record.decision == OwnerDecision.APPLIED ||
                record.decision == OwnerDecision.REJECTED || record.lastVerified != verifiedAt ||
                record.verification != Verification.CONFIRMED || record.opening(now) != Opening.OPEN ||
                MatchCriterion.FUNCTION !in ranked.match.explanations) return@mapNotNull null
            project(ranked, config, profile, providerId, now, zone)
        }
    }

    private fun project(ranked: RankedOpportunity, config: RadarConfig, profile: ConfirmedProfile,
                        providerId: String, now: Instant, zone: ZoneId): Signal? {
        val record = ranked.record
        val notice = record.notice
        val officialId = notice.officialId ?: return null
        val verifiedAt = record.lastVerified ?: return null
        val deadline = notice.deadline ?: return null
        if (!safe(notice.title) || notice.origin != NoticeOrigin.STRUCTURED_OFFICIAL) return null
        val receipt = record.evidence.filter { it.verified && fresh(it.observedAt, now) && it.quote?.let(::safe) == true &&
            it.observedAt == verifiedAt && it.quote?.contains(notice.title) == true && officialSource(it, config) }
            .sortedBy { it.url }.firstOrNull() ?: return null
        val assessment = RadarSemanticMatcher.current(record, config, profile, providerId)
        val fact = if (assessment != null) {
            if (assessment.verdict != ProfessionalVerdict.ALIGNED) return null
            profile.facts.singleOrNull { it.id == assessment.factId }
        } else profile.facts.filter { it.value.trim().equals(notice.title.trim(), ignoreCase = true) }
            .minByOrNull { it.id }
        if (fact == null || !safe(fact.value) || fact.sourceId.isBlank()) return null
        val evidence = listOf(
            SignalEvidence(receipt.url, requireNotNull(receipt.quote), receipt.observedAt, EvidenceKind.VERIFIED_SOURCE),
            SignalEvidence(fact.sourceId, fact.value, verifiedAt, EvidenceKind.CONFIRMED_CONTEXT)
        )
        return Signal(PredictiveEngine.digest(listOf("radar", notice.publisher, officialId)),
            SignalKind.OPPORTUNITY, notice.title, deadline.atZone(zone).toLocalDate(), verifiedAt,
            ranked.match.minimum.toInt().coerceIn(0, 100), evidence)
    }

    fun radarAvailable(state: RadarState, now: Instant): Boolean =
        state.config?.approved == true && state.lastScanAt?.let { fresh(it, now) } == true

    private fun officialSource(evidence: EvidenceReference, config: RadarConfig): Boolean {
        val url = runCatching { java.net.URI(evidence.url) }.getOrNull() ?: return false
        val policy = RadarSources.policies(config.approved).singleOrNull { it.id == evidence.sourceId } ?: return false
        return policy.official && policy.permission == SourcePermission.VERIFIED && policy.approved &&
            url.scheme.equals("https", true) && url.userInfo == null && url.port in setOf(-1, 443) &&
            policy.domains.any { it.equals(url.host, true) }
    }

    private fun safe(text: String) = text.isNotBlank() && OutboundPolicy.clean(text) == text
    private fun fresh(at: Instant, now: Instant) = !at.isAfter(now) && Duration.between(at, now) <= Duration.ofHours(FRESH_HOURS)
}
