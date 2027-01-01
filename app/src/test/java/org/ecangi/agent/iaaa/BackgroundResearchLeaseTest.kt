package org.ecangi.agent.iaaa

import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.Rule
import org.junit.rules.TemporaryFolder

/** Real worker checkpoint and real model dispatch gate, offline fake provider, no paid service. */
class BackgroundResearchLeaseTest {
    @get:Rule val folder = TemporaryFolder()
    private val sourceId = "123e4567-e89b-12d3-a456-426614174000"
    private fun proof() = BackgroundTaskStore.Verified(
        listOf(BackgroundTaskStore.Citation("verified result", "verified result", sourceId)), 0)
    private class Provider : LLMProvider {
        var dispatched = 0
        override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
            dispatched++
            return ModelTurn("fixture")
        }
    }

    @Test fun ownerStopAfterClaimBeforeFirstCallPreventsAnyDispatch() = runBlocking {
        val store = BackgroundTaskStore(folder.root)
        val task = store.create(listOf("research step"))
        val provider = Provider()
        var executionEntered = false
        val result = BackgroundTaskWorker.advanceOne(store, task.id, "worker",
            onStart = { _, _ -> store.cancel(task.id) }) {
            executionEntered = true
            provider.ask(JSONArray())
            proof()
        }
        assertEquals(BackgroundTaskWorker.Companion.Outcome.SKIPPED, result)
        assertFalse("A stopped lease cannot enter the execution body", executionEntered)
        assertEquals(0, provider.dispatched)
        assertEquals(BackgroundTaskStore.State.CANCELLED, store.get(task.id)?.state)
    }

    @Test fun ownerStopBetweenModelCallsPreventsSecondDispatchAndPublication() = runBlocking {
        val store = BackgroundTaskStore(folder.root)
        val task = store.create(listOf("research step"))
        val provider = Provider()
        val result = BackgroundTaskWorker.advanceOne(store, task.id, "worker") {
            provider.ask(JSONArray())
            store.cancel(task.id)
            provider.ask(JSONArray())
            proof()
        }
        assertEquals(BackgroundTaskWorker.Companion.Outcome.SKIPPED, result)
        assertEquals(1, provider.dispatched)
        val saved = requireNotNull(store.get(task.id))
        assertEquals(0, saved.next)
        assertEquals(BackgroundTaskStore.State.CANCELLED, saved.state)
        assertEquals(emptyList<BackgroundTaskStore.Citation>(), saved.steps.first().citations)
    }

    @Test fun liveLeaseCanDispatchAndPersistVerifiedResult() = runBlocking {
        val store = BackgroundTaskStore(folder.root)
        val task = store.create(listOf("research step"))
        val provider = Provider()
        val result = BackgroundTaskWorker.advanceOne(store, task.id, "worker") {
            provider.ask(JSONArray())
            proof()
        }
        assertEquals(BackgroundTaskWorker.Companion.Outcome.FINISHED, result)
        assertEquals(1, provider.dispatched)
        assertEquals("verified result", store.get(task.id)?.steps?.first()?.answer)
    }
}
