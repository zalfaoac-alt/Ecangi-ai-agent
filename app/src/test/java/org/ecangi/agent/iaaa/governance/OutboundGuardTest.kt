package org.ecangi.agent.iaaa.governance

import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.ecangi.agent.cleanv2.GeminiVisionClient
import org.ecangi.agent.iaaa.DeepSeekNativeProvider
import org.ecangi.agent.iaaa.stream.ReplyStream
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class OutboundGuardTest {
    private val card = "4111 1111 1111 1111"
    private val question = JSONArray().put(JSONObject().put("role", "user").put("content", "بطاقتي $card"))
    private val sent = ArrayList<String>()

    private fun wire(type: String, reply: String) = OkHttpClient.Builder().addInterceptor(Interceptor { chain ->
        sent += Buffer().also { chain.request().body!!.writeTo(it) }.readUtf8()
        Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
            .body(reply.toResponseBody(type.toMediaType())).build()
    }).build()

    @Test fun deepSeekNeverReceivesTheCardAndHeReadsIt() = runBlocking {
        val reply = JSONObject().put("choices", JSONArray().put(JSONObject().put("finish_reason", "stop")
            .put("message", JSONObject().put("content", "بطاقتك PRIVATE-CARD-1"))))
        val turn = DeepSeekNativeProvider({ "k" }, listOf("deepseek-flash"), wire("application/json", reply.toString()))
            .complete(question, JSONArray(), "auto")
        assertEquals("بطاقتك $card", turn.content)
        assertEquals(1, sent.size)
        assertFalse("1111" in sent.single())
    }

    @Test fun theLiveTextShowsTheValueAndNeverTheName() = runBlocking {
        val shown = ArrayList<String>()
        val stream = ReplyStream({ shown += it }, object : () ->
            Long { var now = 0L; override fun invoke(): Long { now += 100; return now } })
        val pieces = listOf("بطاقتك PRIV", "ATE-CARD", "-1 صالحة")
        val events = pieces.joinToString("") { "data: " + JSONObject().put("choices", JSONArray().put(JSONObject()
            .put("delta", JSONObject().put("content", it)))) + "\n\n" } + "data: [DONE]\n\n"
        kotlinx.coroutines.withContext(stream) { ReplyStream.round {
            DeepSeekNativeProvider({ "k" }, listOf("deepseek-flash"), wire("text/event-stream", events))
                .complete(question, JSONArray(), "auto") } }
        assertEquals("بطاقتك $card صالحة", shown.last())
        assertTrue(shown.none { "PRIV" in it })
        assertEquals("بطاقتك $card صالحة", stream.unfinished())
    }

    @Test fun geminiGetsTheNameAndItsAnswerTheValue() = runBlocking {
        val request = JSONObject().put("contents", JSONArray().put(JSONObject().put("parts", JSONArray()
            .put(JSONObject().put("text", "قارن $card بالصورة"))
            .put(JSONObject().put("inline_data", JSONObject().put("mime_type", "image/png").put("data",
                "4111111111111111"))))))
        val answer = GeminiVisionClient({ "k" }, listOf("m"), send = { _, _, body -> sent += body
            200 to JSONObject().put("candidates", JSONArray().put(
                JSONObject().put("text", "هي PRIVATE-CARD-1"))).toString() })
            .generate(request.toString())
        assertFalse(card in sent.single())
        assertTrue("4111111111111111" in sent.single())
        assertTrue(card in answer)
    }

    @Test fun aRequestThatStillHoldsASecretIsNotSent() {
        assertThrows(OutboundGuard.Blocked::class.java) { OutboundGuard.inspect(question) }
        assertThrows(OutboundGuard.Blocked::class.java) { OutboundGuard.inspect(JSONObject().put("extra", card)) }
    }

    @Test fun aSecretWhereNoTextBelongsStopsTheRequest() {
        val odd = JSONArray().put(JSONObject().put("role", "user").put("content", "سؤال").put("note", card))
        val calls = intArrayOf(0)
        assertThrows(OutboundGuard.Blocked::class.java) { runBlocking {
            OutboundGuard.through(odd) { calls[0]++; org.ecangi.agent.iaaa.ModelTurn("x") } } }
        assertEquals(0, calls[0])
    }

    @Test fun aCheckThatBreaksStopsTheRequest() {
        assertThrows(OutboundGuard.Blocked::class.java) { OutboundGuard.protect(JSONArray().put("not a message")) }
    }
}
