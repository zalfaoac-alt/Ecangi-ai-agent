package org.ecangi.agent.hybrid

import org.junit.Assert.*
import org.junit.Test

class FreeEconomyPolicyTest {
    @Test fun usesPreferredEnabledFreeServiceThenAlternatives() {
        val toggles = mapOf(CloudService.GEMINI to true,
            CloudService.OPENROUTER_FREE to true, CloudService.GROQ_FREE to true)
        assertEquals(listOf(CloudService.GROQ_FREE, CloudService.OPENROUTER_FREE,
            CloudService.GEMINI), FreeEconomyPolicy.candidates(true, toggles,
            toggles.keys, emptySet(), CloudService.GROQ_FREE))
    }

    @Test fun neverCallsPaidKeysOrUnattestedCloudAccounts() {
        assertFalse(FreeEconomyPolicy.maySendAutomatically(CloudService.DEEPSEEK, true))
        assertFalse(FreeEconomyPolicy.maySendAutomatically(CloudService.OPENAI, true))
        assertFalse(FreeEconomyPolicy.maySendAutomatically(CloudService.GEMINI, false))
        assertTrue(FreeEconomyPolicy.maySendAutomatically(CloudService.OPENROUTER_FREE, true))
        assertTrue(FreeEconomyPolicy.candidates(true,
            mapOf(CloudService.DEEPSEEK to true, CloudService.OPENAI to true),
            setOf(CloudService.DEEPSEEK, CloudService.OPENAI), emptySet(),
            CloudService.DEEPSEEK).isEmpty())
    }

    @Test fun offlineCooldownAndMissingKeysPreventRequests() {
        val toggles = mapOf(CloudService.OPENROUTER_FREE to true)
        val keys = setOf(CloudService.OPENROUTER_FREE)
        assertTrue(FreeEconomyPolicy.candidates(false, toggles, keys, emptySet(),
            CloudService.OPENROUTER_FREE).isEmpty())
        assertTrue(FreeEconomyPolicy.candidates(true, toggles, keys, keys,
            CloudService.OPENROUTER_FREE).isEmpty())
        assertTrue(FreeEconomyPolicy.candidates(true, toggles, emptySet(), emptySet(),
            CloudService.OPENROUTER_FREE).isEmpty())
    }

    @Test fun paidModelCannotBeMistakenForFreeModel() {
        assertEquals("openrouter/free",
            FreeEconomyPolicy.fixedFreeModel(CloudService.OPENROUTER_FREE))
        assertEquals("openai/gpt-oss-120b",
            FreeEconomyPolicy.fixedFreeModel(CloudService.GROQ_FREE))
        assertNull(FreeEconomyPolicy.fixedFreeModel(CloudService.DEEPSEEK))
    }

    @Test fun financialOptionsRankOnlyPublishedScenarioCost() {
        val options = PaidEscalationAdvisor.ranked()
        assertEquals(3, options.size)
        assertTrue(options.zipWithNext().all { (a, b) -> a.sampleCost() <= b.sampleCost() })
        val report = PaidEscalationAdvisor.report("Free quota exhausted")
        assertTrue(report.contains("No paid request"))
        assertTrue(report.contains("not a live quote"))
        assertTrue(report.contains("Not benchmarked"))
    }
}
