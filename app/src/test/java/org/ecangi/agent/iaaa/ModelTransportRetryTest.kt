package org.ecangi.agent.iaaa

import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class ModelTransportRetryTest {
    @Test fun transientFailureRetries() = runBlocking {
        var calls = 0
        val provider = object : LLMProvider {
            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
                if (++calls == 1) throw IOException("temporary")
                return ModelTurn("ok")
            }
        }
        assertEquals("ok", ModelTransportRetry.complete(provider, JSONArray(), JSONArray(), "auto").content)
        assertEquals(2, calls)
    }

    @Test fun rateLimitDoesNotRetry() = runBlocking {
        var calls = 0
        val provider = object : LLMProvider {
            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
                calls++
                throw IOException("HTTP 429")
            }
        }
        try {
            ModelTransportRetry.complete(provider, JSONArray(), JSONArray(), "auto")
            fail("Expected IOException")
        } catch (e: IOException) {
            assertEquals("HTTP 429", e.message)
        }
        assertEquals(1, calls)
    }
}
