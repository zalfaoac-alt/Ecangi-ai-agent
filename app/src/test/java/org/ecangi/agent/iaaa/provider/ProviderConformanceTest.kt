package org.ecangi.agent.iaaa.provider

import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.ecangi.agent.iaaa.AgentAnswer
import org.ecangi.agent.iaaa.DeepSeekNativeProvider
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.NativeToolCall
import org.ecangi.agent.iaaa.NativeToolOrchestrator
import org.ecangi.agent.iaaa.ToolAuthorization
import org.ecangi.agent.iaaa.ToolDefinition
import org.ecangi.agent.iaaa.ToolPermission
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * MOD-15: the same request, through the real request loop and each real adapter, must give the owner the same
 * behaviour.
 * Only the service at the end of the wire is written here, and it answers all of them alike. How well each model
 * reasons is not decided here: that needs live calls.
 */
class ProviderConformanceTest {
    private class Meter : ModelMeter {
        override fun before() = Unit
        override fun after(micros: Long?) = Unit
    }

    /** One service: it answers each request with the next reply, whole or in pieces, and keeps what it received. */
    private class Service(private val stream: Boolean, private val replies: List<Reply>) {
        val received = mutableListOf<JSONObject>()
        val http: OkHttpClient = OkHttpClient.Builder().addInterceptor { chain ->
            received += JSONObject(Buffer().apply { chain.request().body!!.writeTo(this) }.readUtf8())
            val reply = replies.getOrNull(received.size - 1) ?:
                throw java.io.IOException("Unexpected additional synthetic request")
            val text = if (stream && reply.code == 200) reply.pieces() else reply.whole()
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(reply.code).message("x")
                .header("Content-Type", if (stream) "text/event-stream" else "application/json")
                .body(text.toResponseBody(
                    (if (stream) "text/event-stream" else "application/json").toMediaType())).build()
        }.build()
    }

    private class Reply(val message: JSONObject, val finish: String, val code: Int = 200) {
        private val usage = JSONObject().put("prompt_tokens", 1).put("completion_tokens", 1).put("cost", 0)
        fun whole() = if (code != 200) """{"error":{"message":"refused"}}""" else JSONObject().put("usage", usage)
            .put("choices", JSONArray().put(JSONObject().put("message", message).put("finish_reason",
                finish))).toString()
        fun pieces(): String {
            val delta = JSONObject(message.toString()).put("role", "assistant")
            delta.optJSONArray("tool_calls")?.let { for (i in 0 until it.length()) it.getJSONObject(i).put("index", i) }
            fun line(part: JSONObject, end: Any) = "data: " + JSONObject().put("choices", JSONArray()
                .put(JSONObject().put("index", 0).put("delta", part).put("finish_reason", end))) + "\n\n"
            return line(delta, JSONObject.NULL) + line(JSONObject(), finish) +
                "data: " + JSONObject().put("choices", JSONArray()).put("usage", usage) + "\n\ndata: [DONE]\n\n"
        }
    }

    private fun says(text: String, finish: String = "stop") = Reply(JSONObject().put("content", text), finish)
    private fun wants(id: String, tool: String, arguments: String, finish: String = "tool_calls") =
        Reply(JSONObject().put("content", JSONObject.NULL)
        .put("tool_calls", JSONArray().put(JSONObject().put("id", id).put("type", "function")
            .put("function", JSONObject().put("name", tool).put("arguments", arguments)))), finish)

    private class Adapter(val name: String, val stream: Boolean, val open: (OkHttpClient) -> LLMProvider)

    private val adapters = listOf(
        Adapter("DeepSeek", false) { DeepSeekNativeProvider({ "k" }, listOf("deepseek-flash"), it) },
        Adapter("compatible", false) {
        OpenAiCompatibleProvider(checkNotNull(BackupModel.of("One", "https://api.one.example/v1", "m-1", "1", "2")),
        "k", Meter(), it) },
        Adapter("compatible, streaming", true) {
        OpenAiCompatibleProvider(checkNotNull(BackupModel.of("One", "https://api.one.example/v1", "m-1", "1",
        "2")).copy(stream = true), "k", Meter(), it) },
        Adapter("free router", false) { OpenAiCompatibleProvider(ProviderWorld.model("free"), "k", Meter(), it) })

    private class Seen(val answer: Result<AgentAnswer>, val ran: List<String>, val asked: List<String>,
        val received: List<JSONObject>)

    private fun through(adapter: Adapter, replies: List<Reply>, question: String = "How long is the road to Zahle?",
        allow: Boolean = false): Seen {
        val ran = mutableListOf<String>(); val asked = mutableListOf<String>()
        fun tool(name: String) = object : NativeTool {
            override val definition = ToolDefinition(name, "test $name", JSONObject().put("type", "object"))
            override suspend fun execute(arguments: JSONObject): String { ran += "$name $arguments"; return """{"ok":true,"km":55}""" }
        }
        val owner = object : ToolAuthorization {
            override suspend fun approved(call: NativeToolCall, arguments: JSONObject): Boolean {
                asked += "${call.name} $arguments"; return allow }
        }
        val service = Service(adapter.stream, replies)
        val loop = NativeToolOrchestrator(adapter.open(service.http), listOf(tool("get_time"), tool("forget")),
            mapOf("get_time" to ToolPermission.READ_ONLY, "forget" to ToolPermission.APPROVAL_REQUIRED), owner,
            allowModules = false)
        val answer = runBlocking {
            runCatching { loop.run(question, listOf("user" to "I live in Beirut", "assistant" to "Noted.")) } }
        assertTrue("${adapter.name}: ${service.received.size} requests exceeded ${replies.size} scripted responses",
            service.received.size <= replies.size)
        return Seen(answer, ran, asked, service.received)
    }

    /** Each adapter's result for the same service, by name; the first one is the measure. */
    private fun <T> alike(replies: () -> List<Reply>, question: String = "How long is the road to Zahle?",
        allow: Boolean = false, what: (Seen) -> T): T {
        val all = adapters.associate { it.name to what(through(it, replies(), question, allow)) }
        assertEquals(all.toString(), 1, all.values.toSet().size)
        return all.values.first()
    }

    private fun heard(body: JSONObject): String {
        val messages = body.getJSONArray("messages")
        return (0 until messages.length()).map { messages.getJSONObject(it) }.joinToString("\n") {
            it.getString("role") + "|" +
                (if (it.optString("content").startsWith("Current device time")) "time" else it.optString("content")) +
                "|" +
                it.optString("tool_call_id") + "|" + it.optJSONArray("tool_calls") }
    }

    @Test fun rulesHistoryQuestionAndToolsArriveTheSame() {
        val seen = alike({ listOf(says("55 km")) }) { s ->
            heard(s.received.single()) + s.received.single().getJSONArray("tools") }
        for (part in listOf("system|", "user|I live in Beirut", "assistant|Noted.", "How long is the road", "get_time",
            "forget")) assertTrue(part, part in seen)
    }

    @Test fun aToolRoundEndsTheSame() {
        val (answer, ran, second) = alike({ listOf(wants("c1", "get_time", """{"zone":"Asia/Beirut"}"""), says("55 km")) }) { s ->
            Triple(s.answer.getOrThrow().text, s.ran, heard(s.received[1])) }
        assertEquals("55 km", answer)
        assertEquals(listOf("""get_time {"zone":"Asia/Beirut"}"""), ran)
        assertTrue(second, "|c1|" in second && "km" in second)
    }

    @Test fun hisYesAndHisNoMeanTheSame() {
        val calls = { listOf(wants("c1", "forget", """{"key":"old address"}"""), says("done")) }
        assertEquals(emptyList<String>() to 1, alike(calls) { it.ran to it.asked.size })
        assertEquals(1 to 1, alike(calls, allow = true) { it.ran.size to it.asked.size })
    }

    @Test fun aBannedActionIsRefusedWhoeverAsksForIt() =
        assertEquals(emptyList<String>() to emptyList<String>(),
        alike({ listOf(wants("c1", "payment", "{}"), says("no")) }, allow = true) { it.ran to it.asked })

    @Test fun aReplyCutInTheMiddleOfACallRunsNothing() {
        val cut = { listOf(wants("c1", "get_time", """{"zone":"As""", finish = "length"), says("55 km")) }
        assertEquals("55 km" to emptyList<String>(), alike(cut) { it.answer.getOrThrow().text to it.ran })
    }

    /** A whole reply tells the model its mistake, a streamed one is asked again; either way nothing runs and he gets
     * an answer. */
    @Test fun brokenArgumentsRunNothingAndHeStillGetsAnAnswer() {
        val broken = { listOf(wants("c1", "get_time", "{not json"), says("sorry")) }
        assertEquals("sorry" to emptyList<String>(), alike(broken) { it.answer.getOrThrow().text to it.ran })
    }

    @Test fun aReplyTheServiceFilteredIsNeverShownAsHisAnswer() {
        val shown = alike({ listOf(says("half of a forbidden", finish = "content_filter")) }) {
            "half of a forbidden" in it.answer.getOrNull()?.text.orEmpty() }
        assertFalse(shown)
        // The service broke off in the middle: half an answer is not an answer either.
        val interrupted = alike({ List(3) { says("the road is", finish = "insufficient_system_resource") } }) {
            ("the road is" in it.answer.getOrNull()?.text.orEmpty()) to it.received.size }
        assertEquals(false to 3, interrupted)
    }

    @Test fun anEmptyReplyAndAServiceThatIsDownNeverLookLikeAnAnswer() {
        // he is told, in words
        assertTrue(alike({ listOf(says("")) }) { it.answer.getOrNull()?.text.orEmpty().length > 10 })
        for (code in listOf(401, 500)) {
            // Genuine HTTP server errors use the existing four-attempt network policy; a rejected key does not.
            val expected = if (code == 500) 4 else 1
            val leaked = alike({ List(expected) { Reply(JSONObject(), "stop", code) } }) { s ->
                Triple((s.answer.getOrNull()?.text ?: s.answer.exceptionOrNull().toString()).let {
                    "Bearer" in it || "55 km" in it }, s.ran, s.received.size) }
            assertEquals("$code", Triple(false, emptyList<String>(), expected), leaked)
        }
    }

    @Test fun hisPrivateNumbersReachNoneOfThem() {
        val number = "4111 1111 1111 1111"
        val sent = alike({ listOf(says("ok")) }, question = "Is $number a valid card?") { s ->
            number in s.received.toString() || "4111111111111111" in s.received.toString() }
        assertFalse(sent)
    }
}
