package org.ecangi.agent.iaaa.discovery

import org.ecangi.agent.iaaa.creative.ClaimKind
import org.ecangi.agent.iaaa.creative.EvidenceRef
import org.ecangi.agent.iaaa.creative.InsightItem
import org.ecangi.agent.iaaa.creative.PreMortem
import org.ecangi.agent.iaaa.creative.PriorArt
import org.ecangi.agent.iaaa.creative.Stance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class HypothesisTest {
    private fun ref(url: String, stance: Stance) = EvidenceRef("s", null, url, 0, stance, "q", "v")

    @Test fun `an idea keeps its supporting sources and its search result, not a claim of novelty`() {
        val refs = listOf(ref("https://a", Stance.SUPPORTS), ref("https://b", Stance.CONTRADICTS),
            ref("https://a", Stance.SUPPORTS), ref("", Stance.SUPPORTS))
        val item = InsightItem("Night orders", "Order when freight is cheap", "why", refs, "step", "risk",
            PreMortem("x", "y", "z"), PriorArt.NOT_FOUND_IN_SEARCH_SCOPE, ClaimKind.HYPOTHESIS,
            emptyList(), emptyList(), 2, 2)
        val h = InsightBridge.hypothesis("h1", item, Prediction("margin", 0.05), 2.0)
        assertEquals("Night orders: Order when freight is cheap", h.statement)
        assertEquals(listOf("https://a"), h.sources)
        assertEquals(PriorArt.NOT_FOUND_IN_SEARCH_SCOPE, h.novelty)
    }

    @Test fun `a prediction must say beforehand what counts`() {
        listOf(0.0, 1.0, -0.1, Double.NaN).forEach {
            assertThrows(IllegalArgumentException::class.java) { Prediction("m", it) }
        }
        assertThrows(IllegalArgumentException::class.java) { Hypothesis("h", " ", null) }
        assertThrows(IllegalArgumentException::class.java) { Hypothesis("h", "s", null, importance = -1.0) }
    }
}
