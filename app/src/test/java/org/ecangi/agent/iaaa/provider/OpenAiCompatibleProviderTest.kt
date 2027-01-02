package org.ecangi.agent.iaaa.provider

import kotlinx.coroutines.withContext
import org.ecangi.agent.iaaa.stream.StreamFixtures
import org.ecangi.agent.iaaa.stream.ReplyStream
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.SocketPolicy
import kotlinx.coroutines.async
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.buffer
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

    @Test fun aBackupModelWholeResponseIsAlsoBoundedBeforeJsonDecoding() = runBlocking {
        val source = object : okio.Source {
            var served = 0L
            override fun read(sink: Buffer, byteCount: Long): Long {
                val n = minOf(10_000_000L - served, byteCount)
                if (n <= 0L) return -1L
                sink.write(ByteArray(n.toInt()) { 'x'.code.toByte() })
                served += n
                return n
            }
            override fun timeout() = okio.Timeout.NONE
            override fun close() = Unit
        }
        val body = object : okhttp3.ResponseBody() {
            private val buffered = source.buffer()
            override fun contentType(): okhttp3.MediaType? = null
            override fun contentLength(): Long = -1
            override fun source(): okio.BufferedSource = buffered
        }
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("fixture").body(
                body).build()
        }.build()
        assertTrue(runCatching { OpenAiCompatibleProvider(model, "fixture", meter, client)
            .complete(JSONArray(), JSONArray(), "none") }.isFailure)
        assertTrue("backup whole response consumed " + source.served + " bytes", source.served < 8_410_000L)
    }

    @Test fun freeOpenRouterRequestEnforcesZeroPricesAndZeroRetention() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody(
                """{"choices":[{"message":{"content":"ok"}}],"usage":{"prompt_tokens":1,"completion_tokens":1}}"""))
            val router = checkNotNull(BackupModel.of("OpenRouter", "https://openrouter.ai/api/v1", "v/m:free", "0",
                "0"))
            val client = OkHttpClient.Builder().addInterceptor { chain ->
                chain.proceed(chain.request().newBuilder().url(server.url("/v1/chat/completions")).build())
            }.build()
            OpenAiCompatibleProvider(router, "dummy", meter, client, OpenAiCompatibleProvider.BillingGuard(freeOnly =
                true))
                .complete(JSONArray(), tools, "auto")
            val body = JSONObject(server.takeRequest().body.readUtf8()).getJSONObject("provider")
            assertTrue(body.getBoolean("zdr"))
            assertTrue(body.getBoolean("require_parameters"))
            assertFalse(body.getBoolean("allow_fallbacks"))
            assertEquals("deny", body.getString("data_collection"))
            val price = body.getJSONObject("max_price")
            for (field in listOf("prompt", "completion", "request", "image"))
                assertEquals(0.0, price.getDouble(field), 0.0)
        }
    }

    @Test fun freeRequestDoesNotHideProviderReportedChargeOrReturnChargedContent() = runBlocking {
        val router = checkNotNull(BackupModel.of("OpenRouter", "https://openrouter.ai/api/v1", "v/m:free", "0", "0"))
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("ok")
                .body(("""{"choices":[{"message":{"content":"reply"}}],"usage":""" +
                    """{"prompt_tokens":1,"completion_tokens":1,"cost":0.000001}}""").toResponseBody()).build()
        }.build()
        val result = runCatching { OpenAiCompatibleProvider(router, "dummy", meter, client, OpenAiCompatibleProvider
            .BillingGuard(freeOnly = true))
            .complete(messages, tools, "auto") }
        assertTrue(result.exceptionOrNull() is ProviderFailure.Unavailable)
        assertEquals(listOf<Long?>(1L), meter.costs)
    }

    @Test fun freeModeRejectsUnverifiedBillingPlansBeforeAnyRequestOrMeterAdmission() = runBlocking {
        val candidates = listOf(
            Triple("Cloudflare", "https://api.cloudflare.com/client/v4/accounts/" + "a".repeat(32) + "/ai/v1",
                "@cf/example"),
            Triple("Groq", "https://api.groq.com/openai/v1", "m"),
            Triple("Gemini", "https://generativelanguage.googleapis.com/v1beta/openai", "m"),
            Triple("OpenRouter", "https://openrouter.ai/api/v1", "v/paid"),
            Triple("OpenRouter", "https://untrusted.example/api/v1", "v/m:free")
        )
        for ((name, endpoint, id) in candidates) {
            val configured = checkNotNull(BackupModel.of(name, endpoint, id, "0", "0"))
            var dispatches = 0
            val client = OkHttpClient.Builder().addInterceptor {
                dispatches++
                Response.Builder().request(it.request()).protocol(Protocol.HTTP_1_1)
                    .code(200).message("ok").body("""{"choices":[{"message":{"content":"ok"}}]}""".toResponseBody())
                        .build()
            }.build()
            val result = runCatching { OpenAiCompatibleProvider(configured, "dummy", meter, client,
                OpenAiCompatibleProvider.BillingGuard(freeOnly = true))
                .complete(messages, tools, "auto") }
            assertTrue("$name: unknown or chargeable plan must be blocked", result.exceptionOrNull() is ProviderFailure
                .Unavailable)
            assertEquals("$name: no calls", 0, dispatches)
            assertTrue(meter.costs.isEmpty())
        }
    }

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

    @Test fun explicitProviderRefusalCannotRequestAToolOrTriggerAFallback() {
        val blocked = JSONObject("""{"choices":[{"finish_reason":"content_filter","message":{
            "content":null,"refusal":"private echo","tool_calls":[{"id":"bad","function":
            {"name":"t","arguments":"{}"}}]}}]}""")
        val error = runCatching { OpenAiCompatibleProvider.turn(blocked) }.exceptionOrNull()
        assertTrue("Provider refusal must be terminal", error is ProviderFailure.Unavailable)
        assertFalse(error?.message.orEmpty().contains("private echo"))
    }

    @Test fun forbiddenHttpResponseIsNotRoutedToAnotherProvider() = runBlocking {
        val e = runCatching { provider(403 to "private echo").complete(messages, tools, "auto") }.exceptionOrNull()
        assertTrue(e is ProviderFailure.Unavailable)
        assertFalse(e?.message.orEmpty().contains("private echo"))
        assertEquals(1, sent.size)
    }

    @Test fun streamingModeUsesSameMeterAndRendersOnlyCompleteTurn() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setHeader("Content-Type", "text/event-stream").setBody(
                "data: {\"choices\":[{\"index\":0,\"delta\":{\"content\":\"bonjour\"},\"finish_reason\":\"stop\"}]}\n\n" +
                "data: {\"choices\":[],\"usage\":{\"prompt_tokens\":2,\"completion_tokens\":3}}\n\n" +
                "data: [DONE]\n\n"))
            val client = OkHttpClient.Builder().addInterceptor { c ->
                c.proceed(c.request().newBuilder().url(server.url("/v1/chat/completions")).build())
            }.build()
            val answer = OpenAiCompatibleProvider(model.copy(stream = true), "key", meter, client)
                .complete(messages, JSONArray(), "none")
            val request = JSONObject(server.takeRequest().body.readUtf8())
            assertTrue(request.getBoolean("stream"))
            assertEquals("bonjour", answer.content)
            assertEquals(listOf<Long?>(8L), meter.costs)
        }
    }

    @Test fun oversizedContextIsRefusedBeforeNetworkInsteadOfDroppingMemory() = runBlocking {
        val guarded = model.copy(contextLimit = 1024)
        val history = JSONArray().put(JSONObject().put("role", "system").put("content", "م".repeat(1024)))
        var dispatched = false
        val client = OkHttpClient.Builder().addInterceptor { dispatched = true; error("not expected") }.build()
        val result = runCatching { OpenAiCompatibleProvider(guarded,"key",meter,client)
            .complete(history, JSONArray(), "none") }
        assertTrue(result.exceptionOrNull() is ProviderFailure.Unavailable)
        assertFalse(dispatched)
        assertEquals(1, history.length())
    }

    @Test fun explicitPolicyFailureNeverUsesOutputLimitCompatibilityRetry() = runBlocking {
        val e = runCatching { provider(400 to """{"error":{"code":"content_policy_violation",
            "message":"max_completion_tokens"}}""").complete(messages,tools,"auto") }.exceptionOrNull()
        assertTrue(e is CompatibleRefusal)
        assertEquals(1, sent.size)
    }

    @Test fun ownerSelectedRouterCannotFallBackAndDisallowsDataCollection() = runBlocking {
        val router = checkNotNull(BackupModel.of("Router","https://openrouter.ai/api/v1","a/b","1","2"))
        val client = OkHttpClient.Builder().addInterceptor { c ->
            sent += c.request()
            Response.Builder().request(c.request()).protocol(Protocol.HTTP_1_1).code(200).message("ok")
                .body("""{"choices":[{"message":{"content":"ok"}}]}""".toResponseBody()).build()
        }.build()
        OpenAiCompatibleProvider(router,"key",meter,client).complete(messages,tools,"auto")
        val policy = body(0).getJSONObject("provider")
        assertFalse(policy.getBoolean("allow_fallbacks"))
        assertEquals("deny",policy.getString("data_collection"))
        assertTrue(policy.getBoolean("require_parameters"))
        assertEquals(1.0,policy.getJSONObject("max_price").getDouble("prompt"),0.0)
        assertEquals(2.0,policy.getJSONObject("max_price").getDouble("completion"),0.0)
    }

    @Test fun ownerRevokingProviderBeforeDispatchOrBeforePublishIsTerminal() = runBlocking {
        var checks = 0
        val client = OkHttpClient.Builder().addInterceptor { c ->
            sent += c.request()
            Response.Builder().request(c.request()).protocol(Protocol.HTTP_1_1).code(200).message("ok")
                .body("""{"choices":[{"message":{"content":"ok"}}]}""".toResponseBody()).build()
        }.build()
        suspend fun revoked(at: Int) = runCatching {
            OpenAiCompatibleProvider(model,"key",meter,client) {
                if (++checks == at) throw ProviderFailure.Unavailable("changed")
            }.complete(messages,tools,"auto")
        }
        assertTrue(revoked(1).exceptionOrNull() is ProviderFailure.Unavailable)
        assertTrue(sent.isEmpty())
        checks = 0
        assertTrue(revoked(3).exceptionOrNull() is ProviderFailure.Unavailable)
        assertEquals(1,sent.size)
    }

    @Test fun successfulJsonEnvelopeWithExplicitRefusalIsTerminal() = runBlocking {
        val e = runCatching { provider(
            200 to """{"error":{"code":403,"metadata":{"error_type":"content_policy_violation"},"message":"secret"}}""")
            .complete(messages,tools,"auto") }.exceptionOrNull()
        assertTrue(e is CompatibleRefusal)
        assertFalse(e?.message.orEmpty().contains("secret"))
        assertEquals(1, sent.size)
    }

    @Test fun disconnectedAfterPostRecordsUnknownOnceAndCapBlocksSecondCall() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST))
            val client = OkHttpClient.Builder().addInterceptor { c ->
                c.proceed(c.request().newBuilder().url(server.url("/v1/chat/completions")).build())
            }.build()
            val cap = object : ModelMeter {
                override fun before() { if (meter.costs.contains(null)) throw ProviderFailure.Unavailable(
                    "unknown spend") }
                override fun after(micros: Long?) { meter.after(micros) }
            }
            val p = OpenAiCompatibleProvider(model, "dummy", cap, client)
            assertTrue(runCatching { p.complete(messages,tools,"auto") }.isFailure)
            assertEquals(1,server.requestCount)
            assertEquals(listOf<Long?>(null),meter.costs)
            assertTrue(runCatching { p.complete(messages,tools,"auto") }.exceptionOrNull() is ProviderFailure
                .Unavailable)
            assertEquals(1,server.requestCount)
            assertEquals(listOf<Long?>(null),meter.costs)
        }
    }

    @Test fun cancellationAfterPostRecordsUnknownOnce() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
            val client = OkHttpClient.Builder().addInterceptor { c ->
                c.proceed(c.request().newBuilder().url(server.url("/v1/chat/completions")).build())
            }.build()
            val p = OpenAiCompatibleProvider(model.copy(stream=true),"dummy",meter,client)
            val job = async(Dispatchers.IO) { p.complete(messages,tools,"auto") }
            assertTrue(server.takeRequest(5,TimeUnit.SECONDS) != null)
            job.cancelAndJoin()
            assertTrue(job.isCancelled)
            assertEquals(listOf<Long?>(null),meter.costs)
        }
    }

    @Test fun brokenSuccessfulBodyIsUnknownButDefiniteRejectionDoesNotCharge() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(401).setBody("denied"))
            server.enqueue(MockResponse().setBody("x".repeat(4096)).setSocketPolicy(SocketPolicy
                .DISCONNECT_DURING_RESPONSE_BODY))
            val client=OkHttpClient.Builder().addInterceptor { c ->
                c.proceed(c.request().newBuilder().url(server.url("/v1/chat/completions")).build())
            }.build()
            val p=OpenAiCompatibleProvider(model,"dummy",meter,client)
            assertTrue(runCatching { p.complete(messages,tools,"auto") }.isFailure)
            assertTrue(meter.costs.isEmpty())
            assertTrue(runCatching { p.complete(messages,tools,"auto") }.isFailure)
            assertEquals(listOf<Long?>(null),meter.costs)
            assertEquals(2,server.requestCount)
        }
    }

    @Test fun dnsFailureBeforeWireDoesNotRecordSpend() = runBlocking {
        val client=OkHttpClient.Builder().dns(object : okhttp3.Dns { override fun lookup(hostname: String): List<java
            .net.InetAddress> = throw java.net.UnknownHostException("controlled") }).build()
        assertTrue(runCatching { OpenAiCompatibleProvider(model,"dummy",meter,client).complete(messages,tools,"auto") }
            .isFailure)
        assertTrue(meter.costs.isEmpty())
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
        assertEquals("Backup HTTP 401", e?.message)
        val echo = runCatching { provider(500 to """{"error":"Bearer key-1 rejected for: hi"}""")
            .complete(messages, tools, "auto") }.exceptionOrNull()
        assertEquals("Backup HTTP 500", echo?.message)
        val page = runCatching { provider(200 to "<html>key-1 hi</html>").complete(messages, tools, "auto") }
            .exceptionOrNull()
        assertEquals("Backup reply was not readable", page?.message)
        listOf(e, echo, page).forEach { failure ->
            generateSequence<Throwable>(failure) { it.cause }.take(9).forEach {
                assertFalse(it.message.orEmpty().contains("key-1"))
            }
        }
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

    @Test fun aRedirectIsNotFollowedSoTheKeyStaysWithItsHost() = runBlocking {
        val other = MockWebServer().apply { start() }
        val first = MockWebServer().apply {
            enqueue(MockResponse().setResponseCode(307).setHeader("Location", other.url("/v1/chat/completions")))
            start()
        }
        val toFirst = OkHttpClient.Builder().addInterceptor { chain ->   // the model address itself must be https
            chain.proceed(chain.request().newBuilder().url(first.url("/v1/chat/completions")).build())
        }.build()
        val e = runCatching { OpenAiCompatibleProvider(model, "key-1", meter, toFirst)
            .complete(messages, tools, "auto") }.exceptionOrNull()
        assertEquals("Backup HTTP 307", e?.message)
        assertEquals(1, first.requestCount)
        assertEquals(0, other.requestCount)
        first.shutdown()
        other.shutdown()
    }

    @Test fun aServiceThatIsDownIsToldFromAnErrorInsideASuccessfulReply() = runBlocking {
        val answer = """{"error":{"code":503,"message":"x"}}"""
        fun failure(code: Int) = runBlocking {
            runCatching { provider(code to answer).complete(messages, tools, "auto") }.exceptionOrNull()
                as CompatibleHttpError
        }
        assertEquals(503, failure(503).code)
        assertTrue(failure(503).serviceDown)
        assertEquals(503, failure(200).code)
        assertFalse(failure(200).serviceDown)
        assertFalse(failure(404).serviceDown)
        assertTrue("an unreadable error page too", compatibleHttpFailure(502, "<html>").let {
            it is CompatibleHttpError && it.serviceDown })
    }

    private fun streamed(vararg replies: String, shown: MutableList<String>): Pair<ReplyStream,
        OpenAiCompatibleProvider> {
        val queue = ArrayDeque(replies.toList())
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("x")
                .header("Content-Type", "text/event-stream").body(queue.removeFirst().toResponseBody()).build()
        }.build()
        var now = 0L
        return ReplyStream({ shown += it }, { now += 100; now }) to
            OpenAiCompatibleProvider(model.copy(stream = true), "key-1", meter, http)
    }

    /** STR-01: another service's answer is shown while it is written, exactly like the first provider's. */
    @Test fun aStreamingServiceShowsItsAnswerWhileItArrives() = runBlocking {
        val shown = mutableListOf<String>()
        val (stream, provider) = streamed(StreamFixtures.answerStream("{\"answer\":\"Hel", "lo\"}"), shown = shown)
        val turn = withContext(stream) { ReplyStream.round { provider.complete(JSONArray(), JSONArray(), "none") } }
        assertEquals("{\"answer\":\"Hello\"}", turn.content)
        assertEquals(listOf("", "Hel", "Hello"), shown)
    }

    @Test fun aToolRoundOrARewriteOfAStreamingServiceShowsNothing() = runBlocking {
        val shown = mutableListOf<String>()
        val (stream, provider) = streamed(StreamFixtures.toolCallStream(), StreamFixtures.answerStream("x"),
            shown = shown)
        val turn = withContext(stream) { ReplyStream.round { provider.complete(JSONArray(), tools, "auto") } }
        assertEquals("open_app", turn.toolCalls.single().name)
        withContext(stream) { provider.complete(JSONArray(), JSONArray(), "none") }
        assertTrue(shown.all { it.isEmpty() })
        assertEquals("", stream.unfinished())
    }

    @Test fun aBrokenStreamKeepsWhatItWrote() = runBlocking {
        val shown = mutableListOf<String>()
        val (stream, provider) = streamed(StreamFixtures.text("Half an ans"), shown = shown)
        val failure = runCatching {
            withContext(stream) { ReplyStream.round { provider.complete(JSONArray(), JSONArray(), "none") } }
        }.exceptionOrNull()
        assertTrue(failure is java.io.IOException)
        assertEquals("Half an ans", stream.unfinished())
    }
}
