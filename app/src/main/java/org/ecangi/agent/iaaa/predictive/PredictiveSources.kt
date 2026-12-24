package org.ecangi.agent.iaaa.predictive

import org.ecangi.agent.iaaa.governance.OutboundPolicy
import org.ecangi.agent.iaaa.promises.CommitmentChannel
import org.ecangi.agent.iaaa.promises.PromiseKind
import org.ecangi.agent.iaaa.promises.PromiseRecord
import org.ecangi.agent.iaaa.promises.PromiseStatus
import org.ecangi.agent.iaaa.radar.ConfirmedFact
import org.ecangi.agent.iaaa.radar.ConfirmedProfile
import org.ecangi.agent.iaaa.radar.EvidenceReference
import org.ecangi.agent.iaaa.radar.MatchCriterion
import org.ecangi.agent.iaaa.radar.NoticeOrigin
import org.ecangi.agent.iaaa.radar.Opening
import org.ecangi.agent.iaaa.radar.OpportunityNotice
import org.ecangi.agent.iaaa.radar.OpportunityRecord
import org.ecangi.agent.iaaa.radar.OwnerDecision
import org.ecangi.agent.iaaa.radar.ProfessionalVerdict
import org.ecangi.agent.iaaa.radar.RadarConfig
import org.ecangi.agent.iaaa.radar.RadarRanker
import org.ecangi.agent.iaaa.radar.RadarSemanticMatcher
import org.ecangi.agent.iaaa.radar.RadarSources
import org.ecangi.agent.iaaa.radar.RadarState
import org.ecangi.agent.iaaa.radar.RankDisposition
import org.ecangi.agent.iaaa.radar.RankedOpportunity
import org.ecangi.agent.iaaa.radar.ScanState
import org.ecangi.agent.iaaa.radar.SourcePermission
import org.ecangi.agent.iaaa.radar.SourcePolicy
import org.ecangi.agent.iaaa.radar.Verification
import java.net.URI
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

/** One read of the saved radar results; [partial] when the source had more than that scan could take. */
internal data class RadarRead(val signals: List<Signal>, val partial: Boolean)

/** Projects existing locally stored records. No acquisition, model calls, or connector operations. */
internal object PredictiveSources {
    private const val MAX_RELEVANCE = 100
    private val ACCOUNT = Regex("[a-f0-9]{64}")

    fun promises(rows: List<PromiseRecord>, now: Instant): List<Signal> = rows.mapNotNull { row ->
        val account = row.sourceAccount?.takeIf(ACCOUNT::matches)
        val due = row.due
        if (account == null || due == null || !grounded(row, due, now)) null else {
            val savedAt = Instant.ofEpochMilli(row.createdAt)
            val kind = if (row.kind == PromiseKind.OWED_BY_OWNER) SignalKind.OWNER_COMMITMENT
                else SignalKind.COUNTERPARTY_COMMITMENT
            // This is evidence from the stored Promises record, not live proof that it remains outstanding.
            val channel = (row.track?.origin?.channel ?: CommitmentChannel.GMAIL).name.lowercase(Locale.ROOT)
            val source = SignalEvidence("$channel:${row.sourceThreadId}/${row.sourceMessageId}", row.evidenceQuote,
                savedAt, EvidenceKind.RECORDED)
            Signal(PredictiveEngine.digest(listOf("promise", account, row.id)), kind, row.what, due, savedAt,
                MAX_RELEVANCE, listOf(source))
        }
    }

    private fun grounded(row: PromiseRecord, due: LocalDate, now: Instant): Boolean =
        row.status == PromiseStatus.OPEN && !row.needsReview && row.evidenceDate == due && row.createdAt >= 0 &&
            PredictiveReceipts.safe(row.what) && PredictiveReceipts.safe(row.evidenceQuote) &&
            !Instant.ofEpochMilli(row.createdAt).isAfter(now)

    /** One approved, fresh scan with the owner's confirmed profile. */
    private data class Review(val config: RadarConfig, val profile: ConfirmedProfile, val providerId: String,
                              val verifiedAt: Instant, val scan: Long, val now: Instant)

    /** Null when the last scan could not read its source: saved opportunities are then unknown, not absent. */
    fun radarRead(state: RadarState, profile: ConfirmedProfile, providerId: String,
                  now: Instant, zone: ZoneId): RadarRead? =
        if (!radarAvailable(state, now)) null else RadarRead(radar(state, profile, providerId, now, zone),
            partial = state.sourcesWithMore.isNotEmpty() || state.lastScanState == ScanState.BUDGET_EXHAUSTED)

    fun radar(state: RadarState, profile: ConfirmedProfile?, providerId: String,
              now: Instant, zone: ZoneId): List<Signal> {
        if (profile == null || !radarAvailable(state, now)) return emptyList()
        val review = Review(requireNotNull(state.config), profile, providerId, requireNotNull(state.lastScanAt),
            state.scanSerial, now)
        return RadarRanker.rank(state, profile, now, providerId)
            .filter { current(it, review) && official(it.record.notice) }.mapNotNull { project(it, review, zone) }
    }

    private fun current(ranked: RankedOpportunity, review: Review): Boolean {
        val record = ranked.record
        return ranked.disposition != RankDisposition.EXCLUDED &&
            record.decision !in setOf(OwnerDecision.APPLIED, OwnerDecision.REJECTED) &&
            record.scan == review.scan && record.verification == Verification.CONFIRMED &&
            record.opening(review.now) == Opening.OPEN && MatchCriterion.FUNCTION in ranked.match.explanations
    }

    private fun official(notice: OpportunityNotice): Boolean = notice.officialId != null &&
        notice.origin == NoticeOrigin.STRUCTURED_OFFICIAL && PredictiveReceipts.safe(notice.title)

    private fun project(ranked: RankedOpportunity, review: Review, zone: ZoneId): Signal? {
        val notice = ranked.record.notice
        val receipt = ranked.record.evidence.filter {
            it.scan == review.scan && PredictiveReceipts.supports(it, notice.title, review.config, review.verifiedAt)
        }.minByOrNull { it.url }
        val fact = confirmedFact(ranked.record, review)
        if (receipt == null || fact == null) return null
        val evidence = listOf(
            SignalEvidence(receipt.url, receipt.quote.orEmpty(), receipt.observedAt, EvidenceKind.VERIFIED_SOURCE),
            SignalEvidence(fact.sourceId, fact.value, review.verifiedAt, EvidenceKind.CONFIRMED_CONTEXT)
        )
        return Signal(PredictiveEngine.digest(listOf("radar", notice.publisher, notice.officialId.orEmpty())),
            SignalKind.OPPORTUNITY, notice.title, requireNotNull(notice.deadline).atZone(zone).toLocalDate(),
            review.verifiedAt, ranked.match.minimum.toInt().coerceIn(0, MAX_RELEVANCE), evidence)
    }

    private fun confirmedFact(record: OpportunityRecord, review: Review): ConfirmedFact? {
        val facts = review.profile.facts
        val assessment = RadarSemanticMatcher.current(record, review.config, review.profile, review.providerId)
        val fact = if (assessment != null) facts.singleOrNull { it.id == assessment.factId }
            ?.takeIf { assessment.verdict == ProfessionalVerdict.ALIGNED }
        else facts.filter { it.value.trim().equals(record.notice.title.trim(), ignoreCase = true) }
            .minByOrNull { it.id }
        return fact?.takeIf { PredictiveReceipts.safe(it.value) && it.sourceId.isNotBlank() }
    }

    fun radarAvailable(state: RadarState, now: Instant): Boolean =
        state.config?.approved == true && state.unavailable.isEmpty() && answered(state) &&
            state.lastScanAt?.let { PredictiveReceipts.fresh(it, now) } == true

    /** Only a finished scan is an answer; one that is unfinished must say which source has more to read. */
    private fun answered(state: RadarState): Boolean = when (state.lastScanState) {
        ScanState.COMPLETE, ScanState.BUDGET_EXHAUSTED -> true
        ScanState.DEGRADED -> state.sourcesWithMore.isNotEmpty()
        ScanState.STOPPED, null -> false
    }
}

/** Only a receipt of one exact scan, from an approved official source and quoting the title, supports a notice. */
internal object PredictiveReceipts {
    private const val FRESH_HOURS = 48L
    private const val HTTPS_PORT = 443
    private const val UNSPECIFIED_PORT = -1

    fun supports(evidence: EvidenceReference, title: String, config: RadarConfig, scannedAt: Instant): Boolean {
        val quote = evidence.quote.orEmpty()
        return evidence.verified && evidence.observedAt == scannedAt && safe(quote) && title in quote &&
            officialSource(evidence, config)
    }

    private fun officialSource(evidence: EvidenceReference, config: RadarConfig): Boolean {
        val url = runCatching { URI(evidence.url) }.getOrNull()
        val policy = RadarSources.policies(config.approved).singleOrNull { it.id == evidence.sourceId }
        return url != null && policy != null && trusted(policy) && direct(url) &&
            policy.domains.any { it.equals(url.host, true) }
    }

    fun trusted(policy: SourcePolicy): Boolean =
        policy.official && policy.permission == SourcePermission.VERIFIED && policy.approved

    private fun direct(url: URI): Boolean = url.scheme.equals("https", true) && url.userInfo == null &&
        url.port in setOf(UNSPECIFIED_PORT, HTTPS_PORT)

    fun safe(text: String): Boolean = text.isNotBlank() && OutboundPolicy.clean(text) == text
    fun fresh(at: Instant, now: Instant): Boolean =
        !at.isAfter(now) && Duration.between(at, now) <= Duration.ofHours(FRESH_HOURS)
}
