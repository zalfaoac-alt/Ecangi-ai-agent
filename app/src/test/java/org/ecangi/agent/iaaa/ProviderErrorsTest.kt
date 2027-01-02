package org.ecangi.agent.iaaa

import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException

class ProviderErrorsTest {
    @Test fun credentialErrorsAreRecognised() {
        assertTrue(ProviderErrors.isCredential(DeepSeekKeyMissing()))
        assertTrue(ProviderErrors.isCredential(GeminiKeyMissing()))
        assertTrue(ProviderErrors.isCredential(IOException("DeepSeek HTTP 401: invalid")))
        assertFalse(ProviderErrors.isCredential(java.net.UnknownHostException("api.deepseek.com")))
        assertFalse(ProviderErrors.isCredential(IOException("DeepSeek HTTP 503")))
    }

    @Test fun missingDeepSeekKeyIsThrownTypedNotTurnedIntoConnectionMessage() = runBlocking {
        val provider = DeepSeekNativeProvider({ "" })
        try {
            NativeToolOrchestrator(provider, emptyList(), emptyMap()).run("hello", envelopeMode = true)
            fail("Expected DeepSeekKeyMissing")
        } catch (_: DeepSeekKeyMissing) {
        }
    }

    @Test fun rejectedKeyIsNotTurnedIntoConnectionMessage() = runBlocking {
        val provider = object : LLMProvider {
            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn =
                throw IOException("DeepSeek HTTP 401: invalid key")
        }
        try {
            NativeToolOrchestrator(provider, emptyList(), emptyMap()).run("hello", envelopeMode = true)
            fail("Expected HTTP 401")
        } catch (e: IOException) {
            assertTrue(e.message!!.contains("401"))
        }
    }
}
