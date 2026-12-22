package org.ecangi.agent.iaaa.provider

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.ecangi.agent.iaaa.ProviderFailure
import org.ecangi.agent.iaaa.composio.PromiseGmailRun
import org.ecangi.agent.iaaa.selfcheck.SelfCheckBoundary
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenAiCompatibleProviderTest {
    private val model = checkNotNull(BackupModel.of("One", "https://api.one.example/v1", "m-1", "1", "2"))
    private val messages = JSONArray("""[{"role":"user","content":"hi"},{"role":"assistant","content":null,
        "reasoning_content":"private","tool_calls":[{"id":"c","type":"function",
        "function":{"name":"t","arguments":"{}"}}]}]""")
    private val tools = JSONArray("""[{"type":"function","function":{"name":"t","parameters":{"type":"object"}}}]""")
    private val sent = mutableListOf<Request>()
    private class Meter(var stop: Boolean = false) : ModelMeter {
        val costs = mutableListOf<Long?>()
        override fun before() { if (stop) throw ProviderFailure.Unavailable("budget") }
        override fun after(micros: Long?) { costs += micros }
    }
    private val meter = Meter()
    private fun provider(vararg replies: Pair<Int, String>): OpenAiCompatibleProvider {
        val queue = ArrayDeque(replies.toList())
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            sent += chain.request()
            val (code, body) = queue.removeFirst()
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(code).message("x")
                .body(body.toResponseBody()).build()
        }.build()
        return OpenAiCompatibleProvider(model, "key-1", meter, http)
    }
    private fun body(n: Int) = JSONObject(Buffer().apply { sent[n].body?.writeTo(this) }.readUtf8())

    @Test fun toolsAndConversationAreSentAndTheReplyIsRead() = runBlocking {
        val turn = provider(200 to """{"choices":[{"finish_reason":"tool_calls","message":{"content":null,"tool_calls":[
            {"id":"c1","type":"function","function":{"name":"t","arguments":"{\"a\":1}"}}]}}],
            "usage":{"prompt_tokens":10,"completion_tokens":5}}""").complete(messages, tools, "auto")
        assertEquals("https://api.one.example/v1/chat/completions", sent[0].url.toString())
        assertEquals("Bearer key-1", sent[0].header("Authorization"))
        assertEquals("m-1", body(0).getString("model"))
        assertEquals("auto", body(0).getString("tool_choice"))
        assertFalse(body(0).toString().contains("reasoning_content"))
        assertTrue(messages.toString().contains("private"))   // the caller's own conversation is not changed
        assertEquals("t", turn.toolCalls.single().name)
        assertNull(turn.content)
        assertEquals(listOf<Long?>(20L), meter.costs)
    }

    @Test fun aCutReplyNeverCarriesToolCalls() {
        val turn = OpenAiCompatibleProvider.turn(JSONObject("""{"choices":[{"finish_reason":"length",
            "message":{"content":"x","tool_calls":[{"id":"c1","function":{"name":"t","arguments":"{"}}]}}]}"""))
        assertTrue(turn.toolCalls.isEmpty())
    }

    @Test fun missingCallIdAndObjectArgumentsAreAccepted() {
        val call = OpenAiCompatibleProvider.turn(JSONObject("""{"choices":[{"message":{"tool_calls":[
            {"function":{"name":"t","arguments":{"a":1}}}]}}]}""")).toolCalls.single()
        assertEquals("backup_0", call.id)
        assertEquals(1, JSONObject(call.arguments).getInt("a"))
    }

    @Test fun theOtherNameOfTheOutputLimitIsTriedOnce() = runBlocking {
        val ok = """{"choices":[{"message":{"content":"ok"}}]}"""
        val turn = provider(400 to "Use max_completion_tokens instead", 200 to ok)
            .complete(messages, JSONArray(), "none")
        assertEquals("ok", turn.content)
        assertFalse(body(1).has("max_tokens"))
        assertTrue(body(1).has("max_completion_tokens"))
        assertFalse(body(1).has("tools"))
        assertEquals(listOf<Long?>(null), meter.costs)   // no token counts: the cost is unknown, not zero
    }

    @Test fun errorsCarryTheCodeAndNeverTheKey() = runBlocking {
        val e = runCatching { provider(401 to "bad").complete(messages, tools, "auto") }.exceptionOrNull()
        assertEquals("Backup HTTP 401: bad", e?.message)
        val twice = runCatching { provider(400 to "max_completion_tokens", 400 to "max_completion_tokens")
            .complete(messages, tools, "auto") }.exceptionOrNull()
        assertTrue(twice?.message.orEmpty().startsWith("Backup HTTP 400"))
    }

    @Test fun aReachedBudgetStopsBeforeAnythingIsSent() = runBlocking {
        meter.stop = true
        val e = runCatching { provider().complete(messages, tools, "auto") }.exceptionOrNull()
        assertTrue(e is ProviderFailure.Unavailable)
        assertTrue(sent.isEmpty())
    }

    @Test fun aSelfCheckNeverSpendsHere() = runBlocking {
        val e = kotlinx.coroutines.withContext(SelfCheckBoundary.Session()) {
            runCatching { provider().complete(messages, tools, "auto") }.exceptionOrNull()
        }
        assertTrue(e is ProviderFailure.Unavailable)
        assertTrue(sent.isEmpty())
    }

    @Test fun aRevokedMailScanSendsNothingAndPublishesNothing() = runBlocking {
        val ok = 200 to """{"choices":[{"message":{"content":"ok"}}]}"""
        var checks = 0
        suspend fun scan(revokedAt: Int) = kotlinx.coroutines.withContext(PromiseGmailRun {
            if (++checks == revokedAt) throw kotlinx.coroutines.CancellationException("revoked")
        }) { runCatching { provider(ok).complete(messages, JSONArray(), "none") } }
        assertTrue(scan(1).isFailure)
        assertTrue(sent.isEmpty())
        checks = 0
        assertTrue(scan(2).isFailure)
        checks = 0
        assertEquals("ok", scan(9).getOrThrow().content)
    }
}
