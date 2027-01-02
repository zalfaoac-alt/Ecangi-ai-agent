package org.ecangi.agent.iaaa

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.ecangi.agent.iaaa.stream.ReplyStream
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.net.UnknownHostException
import java.time.LocalDate
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** REL-08, REL-10: a real connection that breaks at every point of a reply, and a provider that fails in every way. */
class ProviderInterruptionTest {
    @get:Rule val tmp = TemporaryFolder()
    private val server = MockWebServer()
    private val usage by lazy { UsageLedger(File(tmp.root, "usage.json")) }

    @Before fun start() { server.start(); DeepSeekNativeProvider.preferred = 0 }
    @After fun stop() { server.shutdown(); DeepSeekNativeProvider.preferred = 0 }

    private val client by lazy {
        OkHttpClient.Builder().addInterceptor(usage).addInterceptor { chain ->
            chain.proceed(chain.request().newBuilder().url(server.url("/v1/chat/completions")).build())
        }.readTimeout(2, TimeUnit.SECONDS).build()
    }
    private fun provider(client: OkHttpClient = this.client) =
        DeepSeekNativeProvider({ "placeholder-only" }, client = client)

    private fun whole(text: String) = MockResponse().setHeader("Content-Type", "application/json").setBody(
        """{"choices":[{"finish_reason":"stop","message":{"content":"$text"}}],"usage":{"prompt_tokens":10,"completion_tokens":2}}""")

    private fun event(text: String) = "data: {\"choices\":[{\"delta\":{\"content\":\"$text\"}}]}\n\n"
    private val end = "data: {\"choices\":[{\"delta\":{},\"finish_reason\":\"stop\"}],\"usage\":{\"prompt_tokens\":7,\"completion_tokens\":3}}\n\ndata: [DONE]\n\n"
    private fun written(body: String) = MockResponse().setHeader("Content-Type",
        "text/event-stream").setChunkedBody(body, 16)

    private fun ask(provider: LLMProvider = provider()): ModelTurn = runBlocking {
        withTimeout(20_000) { ModelTransportRetry.complete(provider, JSONArray(), JSONArray(), "none",
            listOf(1, 1, 1)) }
    }

    private fun recoversFrom(broken: MockResponse) {
        val before = server.requestCount
        server.enqueue(broken)
        server.enqueue(whole("after"))
        assertEquals("after", ask().content)
        assertEquals(2, server.requestCount - before)
    }

    @Test fun `a connection lost at any point of the reply is asked again and answers`() {
        listOf(SocketPolicy.DISCONNECT_AFTER_REQUEST, SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY,
            SocketPolicy.NO_RESPONSE)
            .forEach { recoversFrom(whole("a long enough reply to be cut in the middle").setSocketPolicy(it)) }
    }

    @Test fun `a reply that arrives cut or garbled is asked again, never shown and never a crash`() {
        for (body in listOf("", "{\"choices\":[", "{}", "{\"choices\":[]}", "{\"choices\":[{}]}", "<html>busy</html>",
            "null"))
            recoversFrom(MockResponse().setHeader("Content-Type", "application/json").setBody(body))
    }

    @Test fun `a busy provider is asked again and a refusal is not`() {
        listOf(500, 502, 503).forEach { recoversFrom(MockResponse().setResponseCode(it).setBody("busy")) }
        listOf(401, 402, 403, 422, 429).forEach { code ->
            val before = server.requestCount
            server.enqueue(MockResponse().setResponseCode(code).setBody("refused"))
            try { ask(); fail("$code must reach the caller") } catch (e: IOException) {
                assertTrue(e.message, "HTTP $code" in e.message!!) }
            assertEquals("asking again would only cost more", 1, server.requestCount - before)
        }
    }

    @Test fun `a provider that stays broken ends with one error after a few tries`() {
        val before = server.requestCount
        repeat(10) { server.enqueue(MockResponse().setResponseCode(503)) }
        try { ask(); fail() } catch (e: IOException) { assertTrue("503" in e.message!!) }
        assertEquals(4, server.requestCount - before)
    }

    @Test fun `no network at all ends with an error he can be told`() {
        val tries = AtomicInteger()
        val offline = OkHttpClient.Builder().addInterceptor { tries.incrementAndGet();
            throw UnknownHostException("api.deepseek.com") }.build()
        try { ask(provider(offline)); fail() } catch (_: UnknownHostException) { }
        assertEquals(4, tries.get())
    }

    @Test fun `running out of memory while reading is a failed reply and the app goes on`() {
        val tight = client.newBuilder().addInterceptor { chain ->
            val real = chain.proceed(chain.request())
            real.newBuilder().body(object : okhttp3.ResponseBody() {
                override fun contentType() = real.body!!.contentType()
                override fun contentLength() = -1L
                override fun source(): okio.BufferedSource = throw OutOfMemoryError("test")
            }).build()
        }.build()
        repeat(5) { server.enqueue(whole("x")) }
        try { ask(provider(tight)); fail() } catch (e: IOException) {
            assertTrue(generateSequence<Throwable>(e) { it.cause }.any { it is OutOfMemoryError }) }
    }

    @Test fun `a reply nested too deep to read is a failed reply and not an endless wait`() = runBlocking {
        server.enqueue(whole("x"))
        val asked = okhttp3.Request.Builder().url(server.url("/")).build()
        try { kotlinx.coroutines.withTimeout(5_000) { client.awaitCancellable(asked) { throw StackOverflowError() } }
            fail() }
        catch (_: IOException) { }
    }

    private suspend fun live(stream: ReplyStream): ModelTurn = kotlinx.coroutines.withContext(stream) {
        ModelTransportRetry.complete(provider(), JSONArray(), JSONArray(), "none", listOf(1, 1, 1))
    }

    @Test fun `words reach the screen while the reply is still being written, and its use is counted`() = runBlocking {
        val first = CompletableDeferred<String>()
        // About a second and a half on the way: the first words must not wait for the last.
        val body = event("Hello ") + event("there ").repeat(20) + end
        server.enqueue(written(body).throttleBody(body.length.toLong() / 5, 300, TimeUnit.MILLISECONDS))
        val answer = async(Dispatchers.IO) { live(ReplyStream(sink = { if (it.isNotBlank()) first.complete(it) })) }
        assertTrue(withTimeout(5_000) { first.await() }.startsWith("Hello"))
        assertTrue("the reply was held back until it was complete", !answer.isCompleted)
        assertTrue(answer.await().content!!.startsWith("Hello there"))
        assertEquals(UsageLedger.Day(1, 7, 0, 3), usage.day(LocalDate.now()))
    }

    @Test fun `a written reply cut or garbled half way is asked again and not doubled`() = runBlocking {
        for (broken in listOf(written(event("half ")).setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY),
            written(event("half ")), written(event("half ") + "data: {\"choi\n\n"))) {
            server.enqueue(broken)
            server.enqueue(written(event("whole") + end))
            var shown = ""
            assertEquals("whole", live(ReplyStream(sink = { shown = it })).content)
            assertEquals("whole", shown)
        }
    }

    @Test fun `stop ends the request on the way at once and nothing is asked again`() = runBlocking {
        val before = server.requestCount
        server.enqueue(whole("late").setBodyDelay(1_500, TimeUnit.MILLISECONDS))
        val asking = async(Dispatchers.IO) { ModelTransportRetry.complete(provider(), JSONArray(), JSONArray(),
            "none") }
        while (server.requestCount == before) delay(10)
        withTimeout(1_000) { asking.cancelAndJoin() }
        delay(400)
        assertEquals(1, server.requestCount - before)
        assertEquals("a reply he stopped", null, usage.day(LocalDate.now()))
        assertFalse("an interrupted reply has no measured usage", usage.measuredDay(LocalDate.now()).complete)
    }

    @Test fun `stop before response headers marks uncertain usage without counting a reply`() = runBlocking {
        val failed = CompletableDeferred<Unit>()
        val witnessed = client.newBuilder().eventListener(object : okhttp3.EventListener() {
            override fun callFailed(call: okhttp3.Call, ioe: IOException) { failed.complete(Unit) }
        }).build()
        val before = server.requestCount
        // A real accepted request with no response headers at all. The body interceptor cannot count a reply.
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        val asking = async(Dispatchers.IO) {
            ModelTransportRetry.complete(provider(witnessed), JSONArray(), JSONArray(), "none")
        }
        withTimeout(1_000) { while (server.requestCount == before) delay(10) }
        withTimeout(1_000) { asking.cancelAndJoin() }
        withTimeout(1_000) { failed.await() }
        assertEquals("no retry after Stop", 1, server.requestCount - before)
        assertEquals("no measured tokens or successful call", null, usage.day(LocalDate.now()))
        assertFalse("dispatched request lost before headers is unknown spend, not measured zero",
            usage.measuredDay(LocalDate.now()).complete)
    }

    @Test fun `a successful retry does not certify unknown usage of the first request`() {
        val before = server.requestCount
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        server.enqueue(whole("retry"))
        assertEquals("retry", ask().content)
        assertEquals(2, server.requestCount - before)
        val day = LocalDate.now()
        assertEquals(UsageLedger.Day(1, 10, 0, 2, partial = true), usage.day(day))
        assertFalse("the earlier dispatched request may also have consumed tokens", usage.measuredDay(day).complete)
    }

    @Test fun `requests at the same time each get their own reply`() = runBlocking {
        server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
            override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): MockResponse {
                val asked = JSONObject(request.body.readUtf8()).getJSONArray("messages").getJSONObject(0).getString(
                    "content")
                return whole("reply to $asked").setBodyDelay((asked.last().code % 4) * 40L, TimeUnit.MILLISECONDS)
            }
        }
        val all = List(12) { n ->
            async(Dispatchers.IO) {
                n to provider().complete(JSONArray().put(JSONObject().put("role", "user").put("content", "q$n")),
                    JSONArray(), "none").content
            }
        }.map { it.await() }
        all.forEach { (n, text) -> assertEquals("reply to q$n", text) }
        assertEquals(12L, usage.day(LocalDate.now())!!.calls)
    }
}
