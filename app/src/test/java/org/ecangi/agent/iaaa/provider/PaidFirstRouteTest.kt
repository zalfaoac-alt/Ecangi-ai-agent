package org.ecangi.agent.iaaa.provider

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.ProviderFailure
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PaidFirstRouteTest {
    private var answer: () -> ModelTurn = { ModelTurn("free") }
    private var ready = true
    private var enabled = true
    private var calls = 0
    private val rest = PrimaryRest { 0L }
    private val route = PaidFirstRoute({ enabled }, { listOf(FreeFirstRoute.Candidate("free", { ready }, object :
        LLMProvider {
        override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
            calls++
            return answer()
        }
    })) }, { "none" }, rest)

    private suspend fun attempt() = route.attempt(JSONArray(), JSONArray(), "auto")?.content
    private suspend fun takeOver(outage: Boolean) = route.takeOver(JSONArray(), JSONArray(), "auto", outage)?.content

    @Test fun aReachedBudgetIsNoOutage() = runBlocking {
        assertNull("his paid primary begins", attempt())
        assertEquals("free", takeOver(outage = false))
        assertFalse(rest.active)
        assertEquals("free goes on", "free", attempt())
        assertEquals("free", route.selectedName)
    }

    @Test fun anOutageLetsTheNextMessageBeginWithAFreeOne() = runBlocking {
        assertEquals("free", takeOver(outage = true))
        assertTrue(rest.active)
        route.paidAnswered()
        assertFalse(rest.active)
    }

    @Test fun whileThePrimaryRestsAFreeOneIsTriedOnceThenThePrimary() = runBlocking {
        rest.begin(); ready = false
        assertNull(attempt()); assertNull(attempt())
        assertEquals(0, calls)
    }

    @Test fun stopAndRefusalAreNotHidden() = runBlocking {
        answer = { throw CancellationException("Stop") }
        assertTrue(runCatching { takeOver(true) }.exceptionOrNull() is CancellationException)
        answer = { throw CompatibleRefusal() }
        assertTrue(runCatching { takeOver(true) }.exceptionOrNull() is CompatibleRefusal)
        answer = { throw PhoneOffline() }
        assertNull(takeOver(true))
        answer = { throw CompatibleHttpError(503) }
        assertNull(takeOver(true))
    }

    @Test fun aSwitchedOffFreeServiceDoesNotGoOn() = runBlocking {
        assertEquals("free", takeOver(true))
        enabled = false
        assertTrue(runCatching { attempt() }.exceptionOrNull() is ProviderFailure.Unavailable)
        assertTrue(runCatching { takeOver(true) }.exceptionOrNull() is ProviderFailure.Unavailable)
        assertEquals(1, calls)
    }
}
