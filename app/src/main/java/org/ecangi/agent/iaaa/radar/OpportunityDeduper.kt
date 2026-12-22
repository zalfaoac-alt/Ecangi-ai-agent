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
        val existingTime = old.lastVerified
        val incomingTime = new.lastVerified
        val selected = when {
            incomingTime == null -> old
            existingTime == null || incomingTime.isAfter(existingTime) -> new
            incomingTime.isBefore(existingTime) -> old
            conflicting(old.notice, new.notice) -> old.copy(verification = Verification.PARTIAL)
            old.verification == Verification.PARTIAL -> old
            else -> old
        }
        val retainedId = selected.notice.officialId ?: old.notice.officialId ?: new.notice.officialId
        return selected.copy(
            notice = selected.notice.copy(officialId = retainedId),
            evidence = (old.evidence + new.evidence)
                .sortedByDescending { it.observedAt }
                .distinctBy { listOf(it.sourceId, it.url, it.quote, it.verified) }
                .toSet(),
            decision = old.decision,
            notified = old.notified
        )
    }

    private fun conflicting(left: OpportunityNotice, right: OpportunityNotice): Boolean =
        left.copy(officialId = null) != right.copy(officialId = null)
}
