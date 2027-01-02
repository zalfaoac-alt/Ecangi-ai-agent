package org.ecangi.agent.iaaa

import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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
    @Test fun failureKindsHaveDistinctMessagesAndAreAllRecognised() {
        val prompt = "User question: Read the file\nAttached content: x"
        val texts = ProviderFailure.Kind.values().map { ProviderFailure.answer(prompt, 1, it) }
        assertEquals(3, texts.map { it.text }.toSet().size)
        texts.forEach { assertTrue(ProviderFailure.isFailure(it, prompt)) }
        assertTrue(texts[2].text.contains("allowed number of steps"))
        assertTrue(ProviderFailure.message("ar", ProviderFailure.Kind.EMPTY).contains("لم تُرجع"))
    }
    @Test fun attachmentLimitSaysIncompleteNotConnection() = runBlocking {
        val provider = object : LLMProvider {
            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String) =
                ModelTurn(null, listOf(NativeToolCall("a", "arithmetic", """{"operation":"add","a":1,"b":2}""")))
        }
        val result = NativeToolOrchestrator(provider, listOf(ArithmeticNativeTool()),
            mapOf("arithmetic" to ToolPermission.READ_ONLY), maxRounds = 1)
            .run("User question: Read the file\nAttached content: private data", envelopeMode = true)
        assertFalse(result.text.contains("connection problem"))
        assertTrue(result.text.contains("allowed number of steps"))
    }

    @Test fun failureAnswersBecomeUnavailableErrorsForTheScreen() {
        val prompt = "ما هي الدولة"
        val failure = ProviderFailure.answer(prompt, 1)
        val error = ProviderFailure.unavailableOrNull(failure, prompt)!!
        assertTrue(error.text.startsWith("تعذّر الوصول"))
        assertNull(ProviderFailure.unavailableOrNull(
            AgentAnswer("{\"mode\":\"chat\",\"answer\":\"Hi\",\"citations\":[]}", emptyList(), 1), prompt))
    }
}
