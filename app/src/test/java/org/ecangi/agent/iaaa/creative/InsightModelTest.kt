package org.ecangi.agent.iaaa.creative

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class InsightModelTest {
    @Test fun thereIsNoGlobalNoveltyClass() {
        assertEquals(setOf("COMMON", "ESTABLISHED", "CROSS_DOMAIN_TRANSFER", "NOT_FOUND_IN_SEARCH_SCOPE",
            "INSUFFICIENT_SEARCH"),
            PriorArt.values().map { it.name }.toSet())
    }

    @Test fun stageSignatureListsOnlyStartedStagesInOrder() {
        val o = InsightOutcome(Status.NONE, false, null, emptyList(), emptyList(), emptyList(), emptyList(),
            emptyList(), emptyList(),
            Usage(0, 0, 0, 0), listOf(TraceEvent("intent", "start"), TraceEvent("search", "not called"),
            TraceEvent("goal", "start")))
        assertEquals(listOf("intent", "goal"), o.stageSignature)
        assertTrue(Status.values().map { it.name }.containsAll(
            listOf("COMPLETE", "PARTIAL", "NONE", "STOPPED", "DIRECT")))
    }
}
