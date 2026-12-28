package org.ecangi.agent.iaaa.provider

import kotlinx.coroutines.test.runTest
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelTransportRetry
import org.ecangi.agent.iaaa.ModelTurn
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class IndependentEmbeddedRetryTest {
    @Test fun aCompletedHttpReplyWithResourceShortageIsNotAConnectionOutage() = runTest {
        val error = badEnding("insufficient_system_resource", null) as CompatibleHttpError
        assertTrue(error.embedded)
        assertFalse(error.serviceDown)
        assertFalse(error.costNothing)
        var attempts = 0
        val fake = object : LLMProvider {
            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
                attempts++; throw error
            }
        }
        val failed = runCatching { ModelTransportRetry.complete(fake, JSONArray(), JSONArray(), "auto") }
        assertSame(error, failed.exceptionOrNull())
        assertEquals(3, attempts)
        assertEquals(1050L, testScheduler.currentTime)
    }
}
