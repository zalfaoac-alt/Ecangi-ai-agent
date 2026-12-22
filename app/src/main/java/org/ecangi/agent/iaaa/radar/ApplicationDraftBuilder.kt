package org.ecangi.agent.iaaa.radar

import java.time.Instant

internal enum class DraftLanguage { ARABIC, FRENCH }
internal enum class DraftRejection { STALE_PROFILE, UNSUPPORTED_FACT, UNCONFIRMED_APPLICATION }

/** A snapshot supplied by the existing authoritative memory adapter, not by a model. */
internal data class ConfirmedFact(val id: String, val value: String, val sourceId: String)
internal data class ConfirmedProfile(val revision: String, val facts: List<ConfirmedFact>)
internal data class DraftFacts(
    val currentRevision: String, val profile: ConfirmedProfile, val selectedIds: List<String>
)

internal sealed interface DraftResult {
    data class Rejected(val reason: DraftRejection) : DraftResult
    data class Ready(
        val body: String,
        val factSources: Set<String>,
        val opportunitySources: Set<String>,
        val applicationMethod: String?
    ) : DraftResult
}

/**
 * Builds a local, reviewable facts-only draft. No free-form qualification supplied by a model
 * can enter the output; there is no send, submit, or payment callback in this component.
 */
internal object ApplicationDraftBuilder {
    fun build(
        record: OpportunityRecord,
        facts: DraftFacts,
        language: DraftLanguage,
        now: Instant
    ): DraftResult = when {
        facts.currentRevision.isBlank() || facts.currentRevision != facts.profile.revision ->
            DraftResult.Rejected(DraftRejection.STALE_PROFILE)
        !canDraft(record, now) -> DraftResult.Rejected(DraftRejection.UNCONFIRMED_APPLICATION)
        else -> {
            val selected = selectFacts(facts.profile, facts.selectedIds)
            if (selected == null) DraftResult.Rejected(DraftRejection.UNSUPPORTED_FACT)
            else localDraft(record, selected, language)
        }
    }

    private fun canDraft(record: OpportunityRecord, now: Instant): Boolean =
        record.verification == Verification.CONFIRMED &&
            record.notice.category !in setOf(NoticeCategory.EMERGING_SIGNAL, NoticeCategory.STRATEGIC_TARGET) &&
            record.decision != OwnerDecision.REJECTED && record.opening(now) != Opening.EXPIRED

    private fun selectFacts(profile: ConfirmedProfile, ids: List<String>): List<ConfirmedFact>? {
        val indexed = profile.facts.groupBy { it.id }
        return ids.distinct().map { id ->
            indexed[id]?.singleOrNull()?.takeIf {
                id.isNotBlank() && it.value.isNotBlank() && it.sourceId.isNotBlank()
            } ?: return null
        }
    }

    private fun localDraft(
        record: OpportunityRecord, selected: List<ConfirmedFact>, language: DraftLanguage
    ): DraftResult.Ready {
        val recipient = record.notice.organization ?: record.notice.publisher
        val body = when (language) {
            DraftLanguage.ARABIC -> "إلى $recipient\nالموضوع: ${record.notice.title}\n" +
                "أودّ إبداء اهتمامي بهذه الفرصة.\n" +
                selected.joinToString("\n") { "- ${it.value}" } + "\nمع التقدير."
            DraftLanguage.FRENCH -> "À $recipient\nObjet : ${record.notice.title}\n" +
                "Je souhaite exprimer mon intérêt pour cette opportunité.\n" +
                selected.joinToString("\n") { "- ${it.value}" } + "\nCordialement."
        }
        return DraftResult.Ready(body, selected.map { it.sourceId }.toSet(),
            record.evidence.filter { it.verified }.map { it.url }.toSet(), record.notice.applicationMethod)
    }
}
