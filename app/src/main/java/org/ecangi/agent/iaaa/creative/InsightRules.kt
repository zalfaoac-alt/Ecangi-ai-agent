package org.ecangi.agent.iaaa.creative

data class InsightConfig(
    val minSearches: Int = 2,
    val minPages: Int = 2,
    val maxVerified: Int = 6,
    val samples: Int = 5,
    val tailBelow: Double = 0.10,
    val callTimeoutMs: Long = 25_000L,
    /** How long a private search waits for the owner's answer; its network time is [callTimeoutMs], counted after it. */
    val approvalWaitMs: Long = 120_000L,
    val hitsPerQuery: Int = 4,
    val pagesPerQuery: Int = 2,
    val pageChars: Int = 12_000,
    val quickIdeas: Int = 3,
    val budget: Budget = Budget()
)

internal class Merged(val head: Candidate, val absorbed: MutableList<Candidate>)
internal class Verified(val merged: Merged, val prior: PriorArt, val searchesOk: Int, val pagesRead: Int,
                        val pages: List<Retrieved>, val refs: List<EvidenceRef>, val contradictions: Int,
                        val pagesEvaluated: Int = pagesRead)
internal class Judged(val verified: Verified, val proven: List<EvidenceRef>, val pre: PreMortem?)

/** The engine's deterministic decisions, kept pure so they are testable without any model, provider or network. */
internal object Rules {
    val QUALIFYING = setOf(PriorArt.NOT_FOUND_IN_SEARCH_SCOPE, PriorArt.CROSS_DOMAIN_TRANSFER)

    fun completeness(c: Candidate) = listOf(c.raw.whyOverlooked, c.raw.firstStep, c.raw.risk, c.raw.searchQuery, c.raw.domain).count { it.isNotBlank() }

    fun interleave(all: List<Merged>): List<Merged> {
        val byProvider = all.groupBy { it.head.providerId }.values.map { it.toMutableList() }
        val out = ArrayList<Merged>()
        while (byProvider.any { it.isNotEmpty() }) byProvider.forEach { if (it.isNotEmpty()) out.add(it.removeAt(0)) }
        return out
    }

    fun classify(config: InsightConfig, m: Merged, planned: Int, searchesOk: Int, pages: List<Retrieved>, verdicts: List<Pair<Retrieved, EvidenceVerdict>>): Verified {
        val valid = verdicts.filter { (doc, v) -> doc.basis == Basis.PAGE_READ && Text.contains(doc.text, v.quote) }
        val matches = valid.filter { it.second.sameMechanism }
        val sameDomainHosts = matches.filter { it.second.sameDomain }.map { it.first.host }.distinct()
        val crossHosts = matches.filter { !it.second.sameDomain }.map { it.first.host }.distinct()
        val unverifiedMatches = verdicts.count { (doc, v) -> v.sameMechanism && !(doc.basis == Basis.PAGE_READ && Text.contains(doc.text, v.quote)) }
        // Only a page whose assessment came back complete counts: a failed, quarantined or unverified assessment does
        // not.
        val evaluated = verdicts.filter { (doc, v) ->
            (doc.basis == Basis.PAGE_READ && Text.contains(doc.text, v.quote)) || (!v.sameMechanism && v.stance != Stance.CONTRADICTS)
        }.map { it.first.sourceId }.distinct().size
        val adequate = searchesOk >= config.minSearches && evaluated >= config.minPages
        val prior = when {
            sameDomainHosts.size >= 3 -> PriorArt.COMMON
            sameDomainHosts.isNotEmpty() -> PriorArt.ESTABLISHED
            crossHosts.isNotEmpty() -> PriorArt.CROSS_DOMAIN_TRANSFER
            unverifiedMatches > 0 -> PriorArt.INSUFFICIENT_SEARCH
            adequate -> PriorArt.NOT_FOUND_IN_SEARCH_SCOPE
            else -> PriorArt.INSUFFICIENT_SEARCH
        }
        val refs = valid.map { (doc, v) -> EvidenceRef(doc.sourceId, null, doc.url, doc.retrievedAtMs, v.stance, v.quote.trim(), "QUOTE_FOUND_IN_PAGE_READ") }
        return Verified(m, prior, searchesOk, pages.size, pages, refs, valid.count { it.second.stance == Stance.CONTRADICTS }, evaluated)
    }

    fun disqualification(config: InsightConfig, j: Judged): Pair<String, String>? {
        val c = j.verified.merged.head
        return when {
            j.verified.prior == PriorArt.COMMON -> "COMMON" to "found on several independent sites in the same domain"
            j.verified.prior == PriorArt.ESTABLISHED -> "ESTABLISHED" to "already described in the same domain"
            j.verified.prior == PriorArt.INSUFFICIENT_SEARCH -> "INSUFFICIENT_SEARCH" to
                "searches ${j.verified.searchesOk}/${config.minSearches}, pages assessed ${j.verified.pagesEvaluated}/${config.minPages}"
            j.verified.contradictions > 0 -> "CONTRADICTED_BY_EVIDENCE" to "a source read says it does not work"
            j.pre == null -> "FEASIBILITY_NOT_ASSESSED" to "no feasibility assessment came back"
            j.proven.none { it.sourceId != null } -> "UNPROVEN_FEASIBILITY" to "no page that was read and assessed supports it"
            j.pre.failureCause.isBlank() -> "NO_PRE_MORTEM" to "the biggest failure cause is missing"
            c.raw.whyOverlooked.isBlank() || c.raw.firstStep.isBlank() -> "INCOMPLETE_FIELDS" to "why others missed it or the first step is missing"
            else -> null
        }
    }

    fun toItem(j: Judged): InsightItem {
        val v = j.verified
        val c = v.merged.head
        val pre = j.pre!!
        val evidence = (j.proven + v.refs.filter { r -> r.stance == Stance.SUPPORTS && j.proven.none { it.sourceId == r.sourceId && r.sourceId != null } }).distinctBy { it.sourceId ?: it.contextRef }
        return InsightItem(c.raw.title, c.raw.mechanism, c.raw.whyOverlooked, evidence, c.raw.firstStep, pre.failureCause, pre,
            v.prior, ClaimKind.HYPOTHESIS, v.merged.absorbed.map { it.id },
            (listOf(c) + v.merged.absorbed).map { it.providerId }.distinct(), v.searchesOk, v.pagesRead)
    }
}
