package org.ecangi.agent.iaaa.cite

import org.ecangi.agent.iaaa.cite.CitedAnswerVerifier.Citation
import org.junit.Assert.assertEquals
import org.junit.Test

class SourceGroupsTest {
    @Test fun citationsOfTheSamePageShareOneLine() {
        val valid = mapOf(3 to Citation(3, "b", "q"), 1 to Citation(1, "a", "q"), 2 to Citation(2, "a", "q"))
        val urls = mapOf("a" to "https://en.wikipedia.org/wiki/Lebanon", "b" to "https://www.example.org/x/")
        assertEquals(listOf(SourceGroups.Group("https://en.wikipedia.org/wiki/Lebanon", listOf(1, 2)),
            SourceGroups.Group("https://www.example.org/x/", listOf(3))), SourceGroups.build(valid, urls))
        assertEquals("example.org/x", SourceGroups.display("https://www.example.org/x/"))
    }

    @Test fun unknownUrlFallsBackToSourceId() {
        assertEquals(listOf(SourceGroups.Group("a", listOf(1))), SourceGroups.build(mapOf(1 to Citation(1, "a", "q")), emptyMap()))
    }

    private val first = Citation(1, "a", "First source says A.")
    private val second = Citation(1, "b", "Second source says B.")
    private val secondExtra = Citation(1, "b", "Second source also says C.")
    private val unrelated = Citation(2, "b", "Different marker.")
    private val urls = mapOf("a" to "https://a.example/", "b" to "https://b.example/")
    private fun multiSource() = CitedAnswerVerifier.Result(
        CitedAnswerVerifier.Mode.RESEARCH, emptyList(), mapOf(1 to first, 2 to unrelated), emptyMap(),
        bound = mapOf(1 to listOf(first, second, secondExtra), 2 to listOf(unrelated)))

    @Test fun selectingSecondSourceShowsOnlyItsOwnQuotes() {
        val result = multiSource()
        val groups = SourceGroups.fromResult(result, urls)
        assertEquals(listOf(1 to first), SourceGroups.quotesForGroup(result, groups[0], urls))
        assertEquals(listOf(1 to second, 1 to secondExtra, 2 to unrelated),
            SourceGroups.quotesForGroup(result, groups[1], urls))
    }

    @Test fun markerOpensEveryBoundSourceWithoutUnrelatedMarkers() {
        val result = multiSource()
        val selected = SourceGroups.groupsForMarker(SourceGroups.fromResult(result, urls), 1)
        assertEquals(listOf(SourceGroups.Group("https://a.example/", listOf(1)),
            SourceGroups.Group("https://b.example/", listOf(1))), selected)
        assertEquals(listOf(listOf(1 to first), listOf(1 to second, 1 to secondExtra)),
            selected.map { SourceGroups.quotesForGroup(result, it, urls) })
        assertEquals(emptyList<SourceGroups.Group>(), SourceGroups.groupsForMarker(selected, 99))
    }

    @Test fun legacyResultKeepsItsOriginalSourceQuote() {
        val result = CitedAnswerVerifier.Result(CitedAnswerVerifier.Mode.RESEARCH,
            emptyList(), mapOf(1 to first), emptyMap())
        val group = SourceGroups.fromResult(result, emptyMap()).single()
        assertEquals(listOf(1 to first), SourceGroups.quotesForGroup(result, group, emptyMap()))
    }

    @Test fun sourceWithoutMatchingPairsDoesNotBorrowOtherQuotes() {
        assertEquals(emptyList<Pair<Int, Citation>>(), SourceGroups.quotesForGroup(multiSource(),
            SourceGroups.Group("https://unrelated.example/", listOf(1)), urls))
    }
}
