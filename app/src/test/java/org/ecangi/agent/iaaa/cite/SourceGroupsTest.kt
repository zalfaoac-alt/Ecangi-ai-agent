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
}
