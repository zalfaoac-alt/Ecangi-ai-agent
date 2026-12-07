package org.ecangi.agent.iaaa.cite

/** One line per page in the Sources list: "en.wikipedia.org/wiki/Lebanon [1] [2] [3]". */
object SourceGroups {
    data class Group(val url: String, val numbers: List<Int>)

    fun build(valid: Map<Int, CitedAnswerVerifier.Citation>, urlsBySourceId: Map<String, String>): List<Group> =
        buildBound(valid.mapValues { listOf(it.value) }, urlsBySourceId)

    /** D2 (Batch 3): every (marker, source) pair; a marker with two sources appears under both pages. */
    fun buildBound(bound: Map<Int, List<CitedAnswerVerifier.Citation>>, urlsBySourceId: Map<String, String>): List<Group> =
        pairsOf(bound)
            .groupBy { (_, c) -> c.sourceId?.let { urlsBySourceId[it] } ?: c.sourceId.orEmpty() }
            .map { (url, entries) -> Group(url, entries.map { it.first }.distinct().sorted()) }

    /** The (marker, citation) pairs of a result, in marker order: the bound pairs, or the first sources for old results. */
    fun pairs(result: CitedAnswerVerifier.Result): List<Pair<Int, CitedAnswerVerifier.Citation>> =
        pairsOf(result.bound.ifEmpty { result.validCitations.mapValues { listOf(it.value) } })

    private fun pairsOf(bound: Map<Int, List<CitedAnswerVerifier.Citation>>): List<Pair<Int, CitedAnswerVerifier.Citation>> =
        bound.toSortedMap().flatMap { (n, cs) -> cs.map { n to it } }

    fun fromResult(result: CitedAnswerVerifier.Result, urlsBySourceId: Map<String, String>): List<Group> =
        buildBound(result.bound.ifEmpty { result.validCitations.mapValues { listOf(it.value) } }, urlsBySourceId)

    fun display(url: String): String =
        url.removePrefix("https://").removePrefix("http://").removePrefix("www.").trimEnd('/')
}
