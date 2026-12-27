package org.ecangi.agent.iaaa.provider

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.ecangi.agent.iaaa.DeepSeekNativeProvider
import org.ecangi.agent.iaaa.NativeToolOrchestrator
import org.ecangi.agent.iaaa.ToolPermission
import org.ecangi.agent.iaaa.cognitive.DeepThinking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * MOD-09: which model serves which task, measured on the requests that really leave the real loop and the real DeepSeek
 * adapter. The model itself says that a task needs depth; no list of words decides it. A task too long
 * for a model never reaches it: DynamicProviderRouteTest.contextIncompatibleCandidateIsNotContacted. Pictures:
 * BackupSightTest.
 */
class ModelByTaskTest {
    private val sent = mutableListOf<JSONObject>()
    private var strongOffered = true
    /** Whether the scripted model asks for depth on its first answer. */
    private var needsDepth = false

    private val http = OkHttpClient.Builder().addInterceptor { chain ->
        val body = JSONObject(Buffer().also { chain.request().body!!.writeTo(it) }.readUtf8()); sent += body
        val refused = !strongOffered && body.getString("model") == "deepseek-v4-pro"
        val asks = needsDepth && "think_deeply" !in history(body)
        val message = if (!asks) JSONObject().put("content", "answer") else JSONObject().put("content", JSONObject.NULL)
            .put("tool_calls", JSONArray().put(JSONObject().put("id", "c1").put("type", "function").put("function",
                JSONObject().put("name", "think_deeply").put("arguments", """{"reason":"two offers to weigh"}"""))))
        val reply = JSONObject().put("choices", JSONArray().put(JSONObject().put("message", message)
            .put("finish_reason", if (asks) "tool_calls" else "stop")))
        Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(if (refused) 400 else 200)
            .message("Fixture").body((if (refused) "Model Not Exist" else reply.toString()).toResponseBody()).build()
    }.build()

    private fun history(body: JSONObject): String = body.getJSONArray("messages").let { all ->
        (0 until all.length()).map { all.getJSONObject(it) }.filter { it.optString("role") == "assistant" }.toString() }

    private fun ask(question: String) = runBlocking {
        NativeToolOrchestrator(DeepSeekNativeProvider({ "test-key" }, client = http), listOf(DeepThinking.Tool()),
            mapOf(DeepThinking.NAME to ToolPermission.READ_ONLY), allowModules = false).run(question)
    }
    private fun models() = sent.map { it.getString("model") to it.getJSONObject("thinking").getString("type") }

    @Test fun aSimpleTaskStaysOnTheFastModelInOneRequest() {
        val answer = ask("What is the capital of France?")
        assertEquals(listOf("deepseek-flash" to "disabled"), models())
        assertEquals("fast", answer.achievedLevel)
    }

    @Test fun aHardTaskMovesToTheStrongModelAndTheNextOneStartsFastAgain() {
        needsDepth = true
        val answer = ask("قارن بين العرضين وقل لي أيهما أفضل لي")
        assertEquals(listOf("deepseek-flash" to "disabled", "deepseek-v4-pro" to "enabled"), models())
        assertEquals("deep", answer.achievedLevel)
        needsDepth = false; sent.clear()
        ask("Thanks")
        assertEquals(listOf("deepseek-flash" to "disabled"), models())
    }

    @Test fun theWordsOfTheQuestionDoNotChooseTheModel() {
        ask("think deeply, analyse, compare, decide, plan: hi")
        assertEquals("only the model's own judgement moves it", listOf("deepseek-flash" to "disabled"), models())
    }

    @Test fun withoutTheStrongModelTheTaskKeepsItsDepth() {
        needsDepth = true; strongOffered = false
        val answer = ask("Which of the two offers should I take?")
        assertEquals(listOf("deepseek-flash" to "disabled", "deepseek-v4-pro" to "enabled",
            "deepseek-flash" to "enabled"), models())
        assertEquals("deep", answer.achievedLevel)
    }
}
