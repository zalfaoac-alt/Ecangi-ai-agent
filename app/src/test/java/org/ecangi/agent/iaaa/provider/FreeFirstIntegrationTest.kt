package org.ecangi.agent.iaaa.provider

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.GeminiFallbackProvider
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelTurn
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FreeFirstIntegrationTest {
    private fun provider(block: () -> ModelTurn) = object : LLMProvider {
        override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String) = block()
    }
    private suspend fun turn(provider: LLMProvider) = provider.complete(JSONArray(), JSONArray(), "none")

    @Test fun freeFirstUsesFreeBeforePaidAndReviewerUsesPinnedFree() = runBlocking {
        var paid = 0; var free = 0
        val p = provider { paid++; ModelTurn("paid") }
        val f = provider { free++; ModelTurn("free") }
        val wrapper = GeminiFallbackProvider(p, { "" }, { false })
        wrapper.freeFirst = FreeFirstRoute({ true }, { false },
            { listOf(FreeFirstRoute.Candidate("free", { true }, f)) }, { "quota" })
        assertTrue(turn(wrapper).content.orEmpty().contains("free"))
        assertEquals("free", turn(wrapper.primary).content)
        assertEquals(2, free)
        assertEquals(0, paid)
    }

    @Test fun verifiedDailyQuotaCanUseOnlyApprovedPaidPrimary() = runBlocking {
        var original = 0; var paid = 0; var gemini = 0
        val wrapper = GeminiFallbackProvider(provider { original++; ModelTurn("wrong") },
            { gemini++; "" }, { true })
        wrapper.freePaidPrimary = provider { paid++; ModelTurn("paid") }
        wrapper.freeFirst = FreeFirstRoute({ true }, { true }, {
            listOf(FreeFirstRoute.Candidate("free", { true }, provider {
                throw CompatibleHttpError(429, true, true)
            }))
        }, { "quota" })
        assertEquals("paid", turn(wrapper).content)
        assertEquals("paid", turn(wrapper.primary).content)
        assertEquals(2, paid); assertEquals(0, original); assertEquals(0, gemini)
    }

    @Test fun disabledFreeFirstPreservesOriginalPrimary() = runBlocking {
        var free = 0
        val p = provider { ModelTurn("original") }
        val wrapper = GeminiFallbackProvider(p, { "" }, { false })
        wrapper.freeFirst = FreeFirstRoute({ false }, { false }, {
            listOf(FreeFirstRoute.Candidate("free", { true }, provider { free++; ModelTurn("free") }))
        }, { "quota" })
        assertEquals("original", turn(wrapper).content); assertEquals(0, free)
    }
}
