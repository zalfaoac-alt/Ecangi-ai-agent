package org.ecangi.agent.iaaa.stream

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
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
                { SpendMeter.Status(0, 0, false, null) }, { _, m -> withMeter += m }, { "x" },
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

    @Test fun aStreamCutBeforeItsEndFailsSoThatItCanBeRetried() {
        try {
            run(StreamFixtures.text("a"), true, mutableListOf(), mutableListOf())
            org.junit.Assert.fail("a cut stream must fail")
        } catch (e: java.io.IOException) {
            assertTrue(e.message!!.contains("end marker"))
        }
    }
}
