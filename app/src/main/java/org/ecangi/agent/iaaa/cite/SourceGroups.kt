package org.ecangi.agent.iaaa.cite

/** One line per page in the Sources list: "en.wikipedia.org/wiki/Lebanon [1] [2] [3]". */
object SourceGroups {
    data class Group(val url: String, val numbers: List<Int>)

    fun build(valid: Map<Int, CitedAnswerVerifier.Citation>, urlsBySourceId: Map<String, String>): List<Group> =
        buildBound(valid.mapValues { listOf(it.value) }, urlsBySourceId)

    /** D2 (Batch 3): every (marker, source) pair; a marker with two sources appears under both pages. */
    fun buildBound(bound: Map<Int, List<CitedAnswerVerifier.Citation>>, urlsBySourceId: Map<String, String>): List<Group> =
        pairsOf(bound)
            .groupBy { (_, c) -> urlOf(c, urlsBySourceId) }
            .map { (url, entries) -> Group(url, entries.map { it.first }.distinct().sorted()) }

    /** The (marker, citation) pairs of a result, in marker order: the bound pairs, or the first sources for old results. */
    fun pairs(result: CitedAnswerVerifier.Result): List<Pair<Int, CitedAnswerVerifier.Citation>> =
        pairsOf(result.bound.ifEmpty { result.validCitations.mapValues { listOf(it.value) } })

    private fun pairsOf(bound: Map<Int, List<CitedAnswerVerifier.Citation>>): List<Pair<Int, CitedAnswerVerifier.Citation>> =
        bound.toSortedMap().flatMap { (n, cs) -> cs.map { n to it } }

    fun fromResult(result: CitedAnswerVerifier.Result, urlsBySourceId: Map<String, String>): List<Group> =
        buildBound(result.bound.ifEmpty { result.validCitations.mapValues { listOf(it.value) } }, urlsBySourceId)

    /** An inline marker can refer to several pages; expose each of them, limited to that marker. */
    fun groupsForMarker(groups: List<Group>, n: Int): List<Group> =
        groups.filter { n in it.numbers }.map { it.copy(numbers = listOf(n)) }

    /** Only the source/quote pairs actually belonging to the selected page and markers. */
    fun quotesForGroup(result: CitedAnswerVerifier.Result, group: Group,
                       urlsBySourceId: Map<String, String>): List<Pair<Int, CitedAnswerVerifier.Citation>> =
        pairs(result).filter { (n, c) -> n in group.numbers && urlOf(c, urlsBySourceId) == group.url }

    /** The site of an address: "www." and "m." are the same site. */
    fun site(url: String): String = runCatching { java.net.URI(url.trim()).host.orEmpty() }.getOrDefault("")
        .lowercase(java.util.Locale.ROOT).removePrefix("www.").removePrefix("m.")

    enum class Support { NONE, ONE_SITE, SAME_TEXT, OVERLAP, SEVERAL }

    /**
     * SRC-05: do the pages behind this answer speak for themselves? Several pages of one site are one voice, and so are
     * sites that carry the very same text. [Support.SEVERAL] says only that this was not seen, not that they are
     * independent.
     */
    fun support(result: CitedAnswerVerifier.Result, urlsBySourceId: Map<String, String>): Support {
        val said = pairs(result).map { (_, c) -> site(urlOf(c, urlsBySourceId)) to c.quote.orEmpty().filter(Char::isLetterOrDigit).lowercase() }
            .filter { it.first.isNotEmpty() }
        return when {
            said.isEmpty() -> Support.NONE
            said.distinctBy { it.first }.size == 1 -> Support.ONE_SITE
            said.all { it.second.isNotEmpty() } && said.distinctBy { it.second }.size == 1 -> Support.SAME_TEXT
            said.filter { it.second.isNotEmpty() }.groupBy { it.second }.values.any {
                it.distinctBy { pair -> pair.first }.size > 1
            } -> Support.OVERLAP
            else -> Support.SEVERAL
        }
    }

    fun display(url: String): String =
        url.removePrefix("https://").removePrefix("http://").removePrefix("www.").trimEnd('/')
}

private fun urlOf(citation: CitedAnswerVerifier.Citation, urlsBySourceId: Map<String, String>): String =
    citation.sourceId?.let { urlsBySourceId[it] } ?: citation.sourceId.orEmpty()
