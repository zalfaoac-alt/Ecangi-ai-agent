package org.ecangi.agent.iaaa.radar

import java.time.Instant

internal enum class NoticeCategory {
    VERIFIED_VACANCY, CONSULTANCY, PARTNERSHIP, GRANT, TENDER, EMERGING_SIGNAL, STRATEGIC_TARGET
}

internal enum class NoticeOrigin { STRUCTURED_OFFICIAL, LEAD }
internal enum class Audience { INDIVIDUAL, ORGANIZATION, UNKNOWN }
internal enum class Verification { CONFIRMED, PARTIAL, UNVERIFIED }
internal enum class Opening { OPEN, EXPIRED, UNKNOWN, NOT_APPLICABLE }
internal enum class OwnerDecision { NONE, APPLIED, REJECTED, SAVED }

/**
 * An adapter-normalized notice. STRUCTURED_OFFICIAL is reserved for a trusted official-record
 * adapter (not a model, arbitrary web text, email, or caller-supplied classification).
 * Missing facts stay null. A lead never establishes that a vacancy exists.
 */
internal data class OpportunityNotice(
    val publisher: String,
    val officialId: String?,
    val category: NoticeCategory,
    val title: String,
    val location: String?,
    val publishedAt: Instant?,
    val deadline: Instant?,
    val audience: Audience,
    val compensation: String?,
    val applicationMethod: String?,
    val origin: NoticeOrigin,
    val organization: String? = null
) {
    init {
        require(publisher.isNotBlank() && title.isNotBlank())
        require(officialId == null || officialId.isNotBlank())
    }
}

/** Transient acquisition receipt. The raw page is not retained in the normalized record. */
internal data class SourceEvidence(
    val sourceId: String,
    val receiptId: String,
    val url: String,
    val quote: String,
    val rawText: String,
    val observedAt: Instant,
    val httpStatus: Int,
    /** Parsed by the trusted source adapter, independently of any proposed model classification. */
    val documentedNotice: OpportunityNotice? = null
)

internal data class EvidenceReference(
    val sourceId: String,
    val receiptId: String,
    val url: String,
    val quote: String?,
    val observedAt: Instant,
    val verified: Boolean
)

internal data class OpportunityRecord(
    val notice: OpportunityNotice,
    val verification: Verification,
    val evidence: Set<EvidenceReference>,
    val lastVerified: Instant?,
    val decision: OwnerDecision = OwnerDecision.NONE,
    val notified: Boolean = false,
    val professional: RadarProfessionalAssessment? = null
) {
    fun opening(now: Instant): Opening = when {
        verification != Verification.CONFIRMED -> Opening.UNKNOWN
        notice.category == NoticeCategory.EMERGING_SIGNAL || notice.category == NoticeCategory.STRATEGIC_TARGET ->
            Opening.NOT_APPLICABLE
        notice.deadline == null -> Opening.UNKNOWN
        !notice.deadline.isAfter(now) -> Opening.EXPIRED
        else -> Opening.OPEN
    }

    companion object {
        fun assess(
            notice: OpportunityNotice,
            evidence: SourceEvidence,
            registry: OpportunitySourceRegistry,
            now: Instant
        ): OpportunityRecord {
            val contradictory = notice.category == NoticeCategory.VERIFIED_VACANCY &&
                notice.audience != Audience.INDIVIDUAL
            val confirmed = !contradictory && registry.confirms(notice, evidence, now)
            val safeNotice = if (!confirmed && notice.category == NoticeCategory.VERIFIED_VACANCY) {
                notice.copy(category = NoticeCategory.STRATEGIC_TARGET, origin = NoticeOrigin.LEAD)
            } else notice
            val supportedQuote = evidence.quote.takeIf {
                it.isNotBlank() && evidence.rawText.contains(it)
            }
            return OpportunityRecord(
                safeNotice,
                if (confirmed) Verification.CONFIRMED else Verification.UNVERIFIED,
                setOf(EvidenceReference(evidence.sourceId, evidence.receiptId, evidence.url,
                    supportedQuote, evidence.observedAt, confirmed)),
                evidence.observedAt.takeIf { confirmed }
            )
        }
    }
}
