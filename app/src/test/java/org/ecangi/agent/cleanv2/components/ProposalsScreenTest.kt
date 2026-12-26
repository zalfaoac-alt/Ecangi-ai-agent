package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.cleanv2.speaking
import org.ecangi.agent.iaaa.selfimprove.ImprovementProposals
import org.junit.Assert.assertTrue
import org.junit.Test

class ProposalsScreenTest {
    @Test fun cardShowsProblemExamplesRiskAndStatus() {
        val p = ImprovementProposals.Proposal("id", "Title", "Problem text", listOf("ex1", "ex2"), 3, "Fix it", "Low")
        val text = speaking("en") { proposalCardText(p, ImprovementProposals.Status.LATER, false) }
        assertTrue(text.contains("Problem text"))
        assertTrue(text.contains("ex1 | ex2"))
        assertTrue(text.contains("Risk: Low"))
        assertTrue(text.contains("Status: Later"))
        assertTrue(emptyProposalsText().contains("3"))
    }
}
