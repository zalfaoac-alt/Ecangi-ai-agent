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
    private fun provider(vararg replies: Pair<String, String>): DeepSeekNativeProvider {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val buffer = Buffer()
            chain.request().body!!.writeTo(buffer)
            val (finish, text) = replies[minOf(sent.size, replies.lastIndex)]
            sent += JSONObject(buffer.readUtf8())
            val body = JSONObject().put("choices", JSONArray().put(JSONObject().put("finish_reason", finish)
                .put("message", JSONObject().put("content", text))))
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("synthetic")
                .body(body.toString().toResponseBody()).build()
        }.build()
        return DeepSeekNativeProvider({ "fixture" }, models = listOf("deepseek-flash"), client = client)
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
        val deep = object : LLMProvider {
            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
                if (sent.isEmpty()) kotlin.coroutines.coroutineContext[DeepThinking]?.escalate("hard")
                return real.complete(messages, tools, toolChoice)
            }
        }
        val answer = NativeToolOrchestrator(deep, emptyList(), emptyMap()).run("What is the capital of France?")
        assertEquals("Paris is the capital of France.", answer.text)
        assertEquals("fast", answer.achievedLevel)
        assertEquals(listOf("enabled", "enabled", "disabled"), modes())
    }
}
