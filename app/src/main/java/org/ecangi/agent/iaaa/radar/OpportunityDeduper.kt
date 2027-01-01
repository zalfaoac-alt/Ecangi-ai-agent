package org.ecangi.agent.iaaa.radar

import java.util.Locale

/** Conservative canonical identity: distinct official IDs cannot be collapsed by name similarity. */
internal object OpportunityDeduper {
    fun merge(previous: List<OpportunityRecord>, incoming: List<OpportunityRecord>): List<OpportunityRecord> {
        val result = previous.toMutableList()
        for (candidate in incoming) {
            val matches = result.indices.filter { sameIdentity(result[it].notice, candidate.notice) }
            // Prefer an exact ID (including an existing exact ID-less composite) to an ambiguous alias.
            val exactIds = matches.filter { result[it].notice.officialId == candidate.notice.officialId }
            val selected = exactIds.ifEmpty { matches }
            if (selected.size == 1) {
                val index = selected.single()
                result[index] = reconcile(result[index], candidate)
            } else {
                // Ambiguous aliases are retained separately rather than losing another opportunity.
                result += candidate
            }
        }
        return result.toList()
    }

    fun sameIdentity(left: OpportunityNotice, right: OpportunityNotice): Boolean = when {
        left.publisher != right.publisher -> false
        left.officialId != null && right.officialId != null -> left.officialId == right.officialId
        left.category != right.category -> false
        else -> sameComposite(left, right)
    }

    // Never guess from a title alone when a source lacks an official ID.
    private fun sameComposite(left: OpportunityNotice, right: OpportunityNotice): Boolean =
        left.location != null && right.location != null &&
            left.publishedAt != null && right.publishedAt != null &&
            normalize(left.title) == normalize(right.title) &&
            normalize(left.location) == normalize(right.location) && left.publishedAt == right.publishedAt

    private fun normalize(value: String): String =
        value.trim().replace(Regex("\\s+"), " ").lowercase(Locale.ROOT)

    private fun reconcile(old: OpportunityRecord, new: OpportunityRecord): OpportunityRecord {
        // The later scan decides, whatever the clock said; time only orders two readings of one scan.
        val order = compareValuesBy(new, old, { it.scan }, { it.lastVerified })
        val selected = when {
            new.lastVerified == null -> old
            old.lastVerified == null || order > 0 -> new
            order < 0 -> old
            conflicting(old.notice, new.notice) -> old.copy(verification = Verification.PARTIAL)
            old.verification == Verification.PARTIAL -> old
            else -> old
        }
        val retainedId = selected.notice.officialId ?: old.notice.officialId ?: new.notice.officialId
        return selected.copy(
            notice = selected.notice.copy(officialId = retainedId),
            evidence = mergeEvidence(old, new),
            decision = old.decision,
            notified = old.notified,
            professional = new.professional?.takeIf { new.notice.title == selected.notice.title &&
                new.lastVerified == selected.lastVerified } ?: old.professional?.takeIf {
                old.notice.title == selected.notice.title
            }
        )
    }

    private fun mergeEvidence(old: OpportunityRecord, new: OpportunityRecord): Set<EvidenceReference> {
        if (conflicting(old.notice, new.notice)) return old.evidence + new.evidence
        val retained = old.evidence.filterNot { prior ->
            // Keep historical revisions: only the latest observation of each source/URL
            // can be refreshed when the notice and the evidence content are unchanged.
            old.evidence.none { other ->
                sameSource(prior, other) && other.newerThan(prior)
            } && new.evidence.any { next ->
                sameSource(prior, next) && next.quote == prior.quote && next.verified == prior.verified &&
                    !prior.newerThan(next)
            }
        }
        return (retained + new.evidence).toSet()
    }

    private fun sameSource(left: EvidenceReference, right: EvidenceReference): Boolean =
        left.sourceId == right.sourceId && left.url == right.url

    private fun conflicting(left: OpportunityNotice, right: OpportunityNotice): Boolean =
        left.copy(officialId = null) != right.copy(officialId = null)
}
