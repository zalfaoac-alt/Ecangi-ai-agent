package org.ecangi.agent.cleanv2

import java.io.File
import org.ecangi.agent.iaaa.council.CouncilCompare
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Test

class CouncilWordsTest {
    private val code = Regex("\"([A-Z][A-Z0-9_]{3,})\"")

    @Test fun noVerdictAndNoReasonReachesHimAsACode() = speaking("ar") {
        val shown = CouncilCompare.Verdict.entries.map { CouncilWords.verdict(it.name) } +
            listOf("TOO_MANY_CALLS", "HTTP_402", "HTTP_503", "FAILED", "TIMEOUT", "").map(CouncilWords::why)
        shown.forEach { assertFalse(it, Regex("[A-Za-z]").containsMatchIn(it)) }
    }

    /** A limit added to the comparison without words here would silently not be told. */
    @Test fun everyLimitOfTheComparisonHasWords() {
        val source = File("src/main/java/org/ecangi/agent/iaaa/council/CouncilCompare.kt").readText()
        code.findAll(source).map { it.groupValues[1] }.forEach { assertNotNull(it, CouncilWords.limit(it)) }
    }
}
