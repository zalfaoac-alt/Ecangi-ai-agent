package org.ecangi.agent.iaaa.research

import org.junit.Assert.assertTrue
import org.junit.Test

class DeepResearchPromptsTest {
    @Test fun reportPromptCarriesMethodLearningsAndEnvelope() {
        val p = DeepResearchPrompts.report("ادرس الطاقة الشمسية", listOf(
            DeepResearchEngine.Learning("Solar 1,081 MW", "id-1", "https://x.org",
            "capacity reached 1,081 MW in 2024")))
        assertTrue(p.contains("Verified learnings"))
        assertTrue(p.contains("sourceId: id-1"))
        assertTrue(p.contains("labelled as a hypothesis"))
        assertTrue(p.contains("\"mode\":\"research\""))
    }

    @Test fun queryPromptAsksForCounterEvidence() {
        assertTrue(DeepResearchPrompts.queries("q", "q", 3,
            listOf("known")).contains("evidence against the obvious answer"))
    }
}
