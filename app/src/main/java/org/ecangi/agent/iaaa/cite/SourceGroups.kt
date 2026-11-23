package org.ecangi.agent.iaaa.cite

/** One line per page in the Sources list: "en.wikipedia.org/wiki/Lebanon [1] [2] [3]". */
object SourceGroups {
    data class Group(val url: String, val numbers: List<Int>)

    fun build(valid: Map<Int, CitedAnswerVerifier.Citation>, urlsBySourceId: Map<String, String>): List<Group> =
        valid.toSortedMap().entries
            .groupBy { (_, c) -> c.sourceId?.let { urlsBySourceId[it] } ?: c.sourceId.orEmpty() }
            .map { (url, entries) -> Group(url, entries.map { it.key }) }

    fun display(url: String): String =
        url.removePrefix("https://").removePrefix("http://").removePrefix("www.").trimEnd('/')
}
