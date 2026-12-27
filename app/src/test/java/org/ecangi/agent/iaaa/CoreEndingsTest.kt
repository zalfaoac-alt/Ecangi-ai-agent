package org.ecangi.agent.iaaa

import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CoreEndingsTest {
    private val neverCalled = object : LLMProvider {
        override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn =
            error("an attached-file request ends without another model call")
    }

    @Test fun anAttachedFileRequestAtTheLimitEndsWithoutAnotherModelCall() = runBlocking {
        val answer = CoreEndings.atLimit(neverCalled, emptyMap(), JSONArray(), emptyList(), 3, "limit",
            "User question: summarise\nAttached content: x", requiredSatisfied = true)
        assertEquals(3, answer.modelRounds)
        assertTrue(answer.text.isNotBlank())
    }

    @Test fun aFailingFinalCallStillReturnsThePartialAnswer() = runBlocking {
        val failing = object : LLMProvider {
            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn =
                error("down")
        }
        val answer = CoreEndings.atLimit(failing, emptyMap(), JSONArray(), emptyList(), 4, "limit", "What happened?",
            requiredSatisfied = true)
        assertEquals(5, answer.modelRounds)
        assertTrue(answer.toolResults.isEmpty())
    }
}
