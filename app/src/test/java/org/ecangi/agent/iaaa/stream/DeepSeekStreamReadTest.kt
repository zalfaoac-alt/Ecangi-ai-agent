package org.ecangi.agent.iaaa.stream

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.buffer
import org.ecangi.agent.iaaa.DeepSeekNativeProvider
import org.ecangi.agent.iaaa.spend.SpendInterceptor
import org.ecangi.agent.iaaa.spend.SpendMeter
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class DeepSeekStreamReadTest {
    private val sse = "text/event-stream".toMediaType()

    private fun client(
        raw: String,
        requests: MutableList<JSONObject>,
        withMeter: MutableList<Long?>? = null
    ): OkHttpClient =
        OkHttpClient.Builder().apply {
            if (withMeter != null) addInterceptor(SpendInterceptor(
                { SpendMeter.Status(0, 0, false, 1_000_000) }, { _, m -> withMeter += m }, { "x" },
                { Instant.parse("2026-12-12T12:00:00Z") }))
        }.addInterceptor { chain ->
            Buffer().also { chain.request().body!!.writeTo(it) }.readUtf8().let { requests += JSONObject(it) }
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(raw.toResponseBody(sse)).build()
        }.build()

    private fun run(raw: String, streaming: Boolean, requests: MutableList<JSONObject>, shown: MutableList<String>,
                    meter: MutableList<Long?>? = null) = runBlocking {
        val provider = DeepSeekNativeProvider({ "placeholder-only" }, client = client(raw, requests, meter))
        val stream = ReplyStream({ shown += it }, { 0L })
        val context = if (streaming) stream else kotlin.coroutines.EmptyCoroutineContext
        withContext(context) { ReplyStream.round { provider.complete(JSONArray(), JSONArray(), "none") } }
    }

    @Test fun anAnswerRoundStreamsTheAnswerAndReturnsTheWholeTurn() {
        val requests = mutableListOf<JSONObject>()
        val shown = mutableListOf<String>()
        val turn = run(StreamFixtures.answerStream("{\"answer\":\"Hel", "lo\"}"), true, requests, shown)
        assertEquals("{\"answer\":\"Hello\"}", turn.content)
        assertTrue(requests[0].getBoolean("stream"))
        assertTrue(requests[0].getJSONObject("stream_options").getBoolean("include_usage"))
        assertEquals("Hello", shown.last())
        assertEquals("", shown.first())
    }

    @Test fun aWholeModelReplyCannotConsumeAnUnboundedResponseBeforeParsing() = runBlocking {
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
            override fun contentType() = "application/json".toMediaType()
            override fun contentLength(): Long = -1
            override fun source(): okio.BufferedSource = buffered
        }
        val count = java.util.concurrent.atomic.AtomicInteger()
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            count.incrementAndGet()
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("fixture").body(
                body).build()
        }.build()
        val outcome = runCatching {
            org.ecangi.agent.iaaa.ModelTransportRetry.complete(DeepSeekNativeProvider({ "fixture" }, client = http),
                JSONArray(), JSONArray(), "none", listOf(1, 1, 1))
        }
        assertTrue(outcome.exceptionOrNull() is org.ecangi.agent.iaaa.ProviderFailure.Unavailable)
        assertEquals(1, count.get())
        assertTrue("whole response consumed " + source.served + " bytes", source.served < 8_410_000L)
    }

    @Test fun withoutAStreamTheRequestStaysAWholeReplyRequest() {
        val requests = mutableListOf<JSONObject>()
        val body = JSONObject().put("choices", JSONArray().put(JSONObject().put("finish_reason", "stop")
            .put("message", JSONObject().put("content", "whole")))).toString()
        val turn = run(body, false, requests, mutableListOf())
        assertEquals("whole", turn.content)
        assertFalse(requests[0].has("stream"))
    }

    @Test fun aToolRoundWithdrawsItsDraftAndReturnsTheCall() {
        val shown = mutableListOf<String>()
        val turn = run(StreamFixtures.toolCallStream(), true, mutableListOf(), shown)
        assertEquals("open_app", turn.toolCalls.single().name)
        assertEquals("", shown.last())
    }

    @Test fun theMeterRecordsTheStreamedUsageWhenTheStreamEnds() {
        val recorded = mutableListOf<Long?>()
        run(StreamFixtures.answerStream("{\"answer\":\"x\"}"), true, mutableListOf(), mutableListOf(), recorded)
        assertEquals(listOf<Long?>(92_400L), recorded)
    }

    @Test fun aStreamWithoutUsageIsRecordedAsUnavailableNeverAsZero() {
        val recorded = mutableListOf<Long?>()
        val raw = StreamFixtures.text("a") + StreamFixtures.chunk(JSONObject(), "stop") + "data: [DONE]\n\n"
        run(raw, true, mutableListOf(), mutableListOf(), recorded)
        assertEquals(1, recorded.size)
        assertNull(recorded[0])
    }

    @Test fun structuredRefusalAfterAValidToolChunkMustNotReturnTheEarlierTool() {
        val raw = StreamFixtures.toolCallStream().replace("data: [DONE]\n\n",
            """data: {"error":{"code":403,"type":"content_policy_violation"}}""" + "\n\ndata: [DONE]\n\n")
        val shown = mutableListOf<String>()
        val outcome = runCatching { run(raw, true, mutableListOf(), shown) }
        assertTrue(outcome.exceptionOrNull() is org.ecangi.agent.iaaa.provider.CompatibleRefusal)
        assertEquals("", shown.last())
    }

    @Test fun refusalInAWholeDeepSeekEnvelopeCannotBeOverriddenByItsChoice() {
        val raw = """{"error":{"code":403,"type":"content_policy_violation"},"choices":[{"finish_reason":"stop","message":{"content":"fabricated result"}}]}"""
        val outcome = runCatching { run(raw, false, mutableListOf(), mutableListOf()) }
        assertTrue(outcome.exceptionOrNull() is org.ecangi.agent.iaaa.provider.CompatibleRefusal)
    }

    @Test fun aNeverEndingTransportLineIsBoundedBeforeDecoding() {
        val source = object : okio.Source {
            var served = 0L
            override fun read(sink: Buffer, byteCount: Long): Long {
                val n = minOf(2_000_000L - served, byteCount)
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
            override fun contentType() = sse
            override fun contentLength(): Long = -1
            override fun source(): okio.BufferedSource = buffered
        }
        val response = Response.Builder().request(okhttp3.Request.Builder().url("https://example.org").build())
            .protocol(Protocol.HTTP_1_1).code(200).message("fixture").body(body).build()
        response.use {
            assertTrue(runCatching { DeepSeekStreamRead.read(it, ReplyStream({ }, { 0L })) }.isFailure)
        }
        assertTrue("unbounded transport bytes ${source.served}", source.served < 540_000L)
    }

    @Test fun aStreamCutBeforeItsEndFailsSoThatItCanBeRetried() {
        try {
            run(StreamFixtures.text("a"), true, mutableListOf(), mutableListOf())
            org.junit.Assert.fail("a cut stream must fail")
        } catch (e: java.io.IOException) {
            assertTrue(e.message!!.contains("end marker"))
        }
    }

    private fun malformedBatch(delta: String, afterFinish: Boolean = false): Throwable? {
        val valid = """{"tool_calls":[{"index":0,"id":"fixture","function":{"name":"read","arguments":"{}"}}]}"""
        fun event(value: String, ending: String) = "data: " +
            """{"choices":[{"delta":$value,"finish_reason":$ending}]}""" + "\n\n"
        val before = event(valid, if (afterFinish) "\"tool_calls\"" else "null")
        val raw = before + event(delta, "null") + (if (afterFinish) "" else event("{}", "\"tool_calls\"")) +
            "data: [DONE]\n\n"
        val response = Response.Builder().request(okhttp3.Request.Builder().url("https://fixture.invalid").build())
            .protocol(Protocol.HTTP_1_1).code(200).message("fixture").body(raw.toResponseBody(sse)).build()
        return runCatching { response.use { DeepSeekStreamRead.read(it, ReplyStream({}, { 0L })) } }.exceptionOrNull()
    }

    @Test fun malformedToolCallsShapeCannotReturnAnEarlierValidCall() {
        assertTrue(malformedBatch("""{"tool_calls":{"index":0}}""") is java.io.IOException)
    }

    @Test fun malformedFunctionShapeCannotReturnAnEarlierValidCall() {
        assertTrue(malformedBatch("""{"tool_calls":[{"index":0,"function":[]}]}""") is java.io.IOException)
    }

    @Test fun malformedToolCallsAfterTerminalChoiceCannotBeIgnored() {
        assertTrue(malformedBatch("""{"tool_calls":7}""", afterFinish = true) is java.io.IOException)
    }

    @Test fun malformedDeltaShapeCannotReturnAnEarlierValidCall() {
        assertTrue(malformedBatch("[]") is java.io.IOException)
    }
}
