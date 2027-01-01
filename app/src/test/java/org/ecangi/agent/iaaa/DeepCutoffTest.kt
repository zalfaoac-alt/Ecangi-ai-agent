package org.ecangi.agent.iaaa

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.ecangi.agent.iaaa.cognitive.DeepThinking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * In the measurement of 2026-12-26 deep thinking used up its length and sent an empty reply for 25 of 277 questions.
 * The network is replaced here; the provider and the agent loop are the real ones.
 */
class DeepCutoffTest {
    private val sent = mutableListOf<JSONObject>()

    /** Replies in order as finish reason to text; the last one is used again. */
    private fun provider(vararg replies: Pair<String, String>,
        models: List<String> = listOf("deepseek-flash")): DeepSeekNativeProvider {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val buffer = Buffer()
            chain.request().body!!.writeTo(buffer)
            val (finish, text) = replies[minOf(sent.size, replies.lastIndex)]
            sent += JSONObject(buffer.readUtf8())
            finish.toIntOrNull()?.let { code -> return@addInterceptor Response.Builder().request(chain.request())
                .protocol(Protocol.HTTP_1_1).code(code).message("synthetic").body(text.toResponseBody()).build() }
            val body = JSONObject().put("choices", JSONArray().put(JSONObject().put("finish_reason", finish)
                .put("message", JSONObject().put("content", text))))
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("synthetic")
                .body(body.toString().toResponseBody()).build()
        }.build()
        return DeepSeekNativeProvider({ "fixture" }, models = models, client = client)
    }

    /** The model asks for depth with its first request, as think_deeply does. */
    private fun deepFrom(real: LLMProvider) = object : LLMProvider {
        override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
            if (sent.isEmpty()) kotlin.coroutines.coroutineContext[DeepThinking]?.escalate("hard")
            return real.complete(messages, tools, toolChoice)
        }
    }

    private fun modes() = sent.map { it.getJSONObject("thinking").getString("type") }
    private suspend fun DeepSeekNativeProvider.ask() = complete(JSONArray(), JSONArray(), "none")

    @Test fun theSecondCutReplyIsAnsweredByTheFastRoute() = runBlocking {
        val provider = provider("length" to "", "length" to "", "stop" to "short answer")
        val route = DeepThinking().apply { escalate("hard") }
        withContext(route) {
            assertEquals("length", provider.ask().finishReason)
            assertNull("A cut reply is no completed deep answer", route.achieved)
            assertEquals("short answer", provider.ask().content)
        }
        assertEquals(listOf("enabled", "enabled", "disabled"), modes())
        assertEquals("fast", route.achieved)
        assertTrue(sent.last().getJSONArray("messages").getJSONObject(0).getString("content")
            .contains("Do not say or imply that deep thinking was completed"))
    }

    @Test fun aShorterDeepAnswerAfterOneCutStaysDeep() = runBlocking {
        val provider = provider("length" to "", "stop" to "deep answer")
        val route = DeepThinking().apply { escalate("hard") }
        withContext(route) {
            provider.ask()
            assertEquals("deep answer", provider.ask().content)
        }
        assertEquals(listOf("enabled", "enabled"), modes())
        assertEquals("deep", route.achieved)
    }

    @Test fun theOwnerGetsAnAnswerWhenDeepThinkingIsCutTwice() = runBlocking {
        val real = provider("length" to "", "length" to "", "stop" to "Paris is the capital of France.")
        val answer = NativeToolOrchestrator(deepFrom(real), emptyList(),
            emptyMap()).run("What is the capital of France?")
        assertEquals("Paris is the capital of France.", answer.text)
        assertEquals("fast", answer.achievedLevel)
        assertEquals(listOf("enabled", "enabled", "disabled"), modes())
    }

    /** DC-01 (Dot): one extra call after the second cut, whatever becomes of it. */
    @Test fun afterTheSecondCutThereIsExactlyOneMoreCall() = runBlocking {
        for (failure in listOf("404" to "model unavailable", "500" to "server error", "503" to "busy")) {
            sent.clear()
            val real = provider("length" to "", "length" to "", failure, "stop" to "too late",
                models = DeepSeekNativeProvider.DEFAULT_MODELS)
            val route = DeepThinking().apply { escalate("hard") }
            withContext(route) {
                real.ask()
                val outcome = runCatching { ModelTransportRetry.complete(real, JSONArray(), JSONArray(), "none",
                    listOf(1L, 1L)) }
                val error = outcome.exceptionOrNull()
                assertTrue("$failure: $outcome", error is ProviderFailure.LastTry)
                assertFalse("No other service is asked", GeminiFallbackProvider.fallsBack(error!!))
            }
            assertEquals(listOf("enabled", "enabled"), sent.take(2).map {
                it.getJSONObject("thinking").getString("type") })
            assertEquals("cut, cut and one fast try", 3, sent.size)
            assertTrue(sent.last().getString("model") in DeepSeekNativeProvider.DEFAULT_MODELS)
            assertNull("Nothing was completed", route.achieved)
        }
    }

    @Test fun whenTheLastCallFailsTheOwnerIsToldSoAndTheRequestEnds() = runBlocking {
        val real = provider("length" to "", "length" to "", "500" to "server error", "stop" to "too late",
            models = DeepSeekNativeProvider.DEFAULT_MODELS)
        val answer = NativeToolOrchestrator(deepFrom(real), emptyList(),
            emptyMap()).run("What is the capital of France?")
        assertEquals(ProviderFailure.message("en", ProviderFailure.Kind.CONNECTION),
            JSONObject(answer.text).getString("answer"))
        assertEquals(3, sent.size)
    }

    /** Dot, DC-01-B: the chat's own mode, where a reply in the wrong form or language is normally sent back once. */
    @Test fun afterTwoCutsTheThirdReplyIsTheLastWhateverItsForm() = runBlocking {
        val german = """{"mode":"chat","language":"en","answer":"Die Hauptstadt von Frankreich ist Paris und liegt an der Seine.","citations":[]}"""
        for (third in listOf("fixture plain answer", "{\"mode\":\"chat\",\"answer\"", german)) {
            sent.clear()
            val real = provider("length" to "", "length" to "", "stop" to third,
                "stop" to """{"mode":"chat","answer":"a fourth call","citations":[]}""")
            val answer = NativeToolOrchestrator(deepFrom(real), emptyList(), emptyMap())
                .run("What is the capital of France?", envelopeMode = true)
            assertEquals(third, 3, sent.size)
            // Free words are an answer as they are; the app only puts them into its own form.
            assertEquals(third, if (third.startsWith("{")) answer.text else JSONObject(answer.text).getString("answer"))
            assertTrue("the check of its sentences costs no call either", answer.lastCallUsed)
        }
    }

    @Test fun anAnswerWithoutTwoCutsIsStillRepaired() = runBlocking {
        val good = """{"mode":"chat","answer":"Paris","citations":[]}"""
        val real = provider("length" to "", "stop" to "{\"mode\":\"chat\",\"answer\"", "stop" to good)
        val answer = NativeToolOrchestrator(deepFrom(real), emptyList(), emptyMap())
            .run("What is the capital of France?", envelopeMode = true)
        assertEquals(good, answer.text)
        assertEquals(3, sent.size)
        assertFalse(answer.lastCallUsed)
    }
}
