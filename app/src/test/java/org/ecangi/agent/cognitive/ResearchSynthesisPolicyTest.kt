package org.ecangi.agent.cognitive

import org.junit.Assert.*
import org.junit.Test

class ResearchSynthesisPolicyTest {
    @Test fun marketResearchNeedsGrounding() {
        assertTrue(ResearchSynthesisPolicy.needsSources("دراسة السوق اللبناني للمنتجات"))
        assertTrue(ResearchSynthesisPolicy.needsSources("Analyze competing suppliers"))
    }
    @Test fun simpleCalculationDoesNotTriggerPaidResearchRounds() {
        assertFalse(ResearchSynthesisPolicy.needsSources("How much is 2+2?"))
        assertFalse(ResearchSynthesisPolicy.needsSources("احسب 3+5"))
    }
}
