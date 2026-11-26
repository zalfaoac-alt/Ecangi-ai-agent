package org.ecangi.agent.iaaa

import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ProviderFailureTest {
    @Test fun documentDnsFailureShowsArabicMessageOnly() = runBlocking {
        val provider = object : LLMProvider {
            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
                throw java.net.UnknownHostException("private host")
            }
        }
        val result = NativeToolOrchestrator(provider, emptyList(), emptyMap())
            .run("User question: اقرأ الملف\nAttached content: private data", envelopeMode = true)
        assertTrue(JSONObject(result.text).getString("answer").contains("تعذّر الوصول"))
        assertFalse(result.text.contains("private"))
        assertTrue(result.toolResults.isEmpty())
    }
    @Test fun limitOnAttachmentNeverShowsExtracts() = runBlocking {
        val provider = object : LLMProvider {
            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String) =
                ModelTurn(null, listOf(NativeToolCall("a", "arithmetic", """{"operation":"add","a":1,"b":2}""")))
        }
        val result = NativeToolOrchestrator(provider, listOf(ArithmeticNativeTool()),
            mapOf("arithmetic" to ToolPermission.READ_ONLY), maxRounds = 1)
            .run("User question: Read the file\nAttached content: private data", envelopeMode = true)
        assertFalse(result.text.contains("Partial research"))
        assertTrue(result.toolResults.isEmpty())
    }
}
