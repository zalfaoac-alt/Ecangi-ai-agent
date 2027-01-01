package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.cleanv2.speaking
import org.ecangi.agent.iaaa.selfimprove.ImprovementProposals.Proposal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ProposalArabicTest {
    private fun proposal(id: String, count: Int = 4) = Proposal(id, "T", "P", listOf("e"), count, "S", "R")

    @Test fun everyKindHasAnArabicCardWithItsCountAndKey() = speaking("ar") {
        val tool = ProposalArabic.of(proposal("TOOL_FAILURE:composio_execute"))
        assertTrue(tool.title.contains("composio_execute") && tool.problem.contains("4"))
        assertTrue(ProposalArabic.of(proposal("TOOL_FAILURE:screen_tap")).suggestion.contains("نقرة"))
        assertTrue(ProposalArabic.of(proposal("PROVIDER_ERROR:HTTP 503")).problem.contains("HTTP 503"))
        assertEquals("إجابات ضعيفة المصادر", ProposalArabic.of(proposal("LOW_VERIFICATION:research")).title)
        assertTrue(ProposalArabic.of(proposal("REVISION_DISCARDED:x")).problem.contains("4"))
    }

    @Test fun theCardFollowsTheChosenLanguage() {
        val low = proposal("LOW_VERIFICATION:research")
        assertEquals("Weakly sourced answers", speaking("en") { ProposalArabic.of(low).title })
        assertEquals("Réponses mal étayées", speaking("fr") { ProposalArabic.of(low).title })
    }

    @Test fun anUnknownKindFallsBackToTheEnglishProposal() {
        assertEquals("T", ProposalArabic.of(proposal("OTHER:x")).title)
    }
}
