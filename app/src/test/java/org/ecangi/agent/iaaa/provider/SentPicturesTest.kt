package org.ecangi.agent.iaaa.provider

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.ecangi.agent.iaaa.ask
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SentPicturesTest {
    private val blind = checkNotNull(BackupModel.of("One", "https://api.one.example/v1", "m-1", "1", "2"))
    private val seeing = blind.copy(shareAll = true, sees = true)
    private val reply = """{"choices":[{"message":{"content":"75"},"finish_reason":"stop"}],"usage":{"prompt_tokens":1,"completion_tokens":1}}"""
    private val bodies = mutableListOf<JSONObject>()
    private val asked = mutableListOf<Long>()

    private fun provider(model: BackupModel, vararg replies: Pair<Int, String>): OpenAiCompatibleProvider {
        val queue = ArrayDeque(replies.toList())
        val meter = object : ModelMeter {
            override fun before() = Unit
            override fun reserve(atMost: Long) { asked += atMost }
            override fun after(micros: Long?) = Unit
        }
        return OpenAiCompatibleProvider(model, "key", meter, OkHttpClient.Builder().addInterceptor { chain ->
            bodies += JSONObject(Buffer().apply { chain.request().body?.writeTo(this) }.readUtf8())
            val (code, body) = queue.removeFirst()
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(code).message("x")
                .body(body.toResponseBody()).build()
        }.build())
    }

    private fun turn(last: String = "User question: كم المبلغ؟\nImage file: bill.jpg\n" + SentPictures.MARK) =
        JSONArray()
        .put(JSONObject().put("role", "system").put("content", "rules"))
        .put(JSONObject().put("role", "user").put("content", last))
        .put(JSONObject().put("role", "user").put("content", "a later correction"))

    private fun content(body: JSONObject, at: Int): Any = body.getJSONArray("messages").getJSONObject(at).get("content")
    private fun pictures(body: JSONObject) = Regex("image_url").findAll(body.toString()).count() / 2

    private fun sent(model: BackupModel, messages: JSONArray, vararg replies: Pair<Int, String>) = runBlocking {
        withContext(SentPictures().apply { add(listOf(ByteArray(3) { 1 }, ByteArray(3) { 2 })) }) {
            provider(model, *replies).ask(messages).content
        }
    }

    @Test fun aMindThatSeesReceivesThePicturesInTheMessageThatSpeaksOfThem() {
        assertEquals("75", sent(seeing, turn(), 200 to reply))
        val parts = content(bodies.single(), 1) as JSONArray
        assertEquals(3, parts.length())
        assertTrue(parts.getJSONObject(0).getString("text").contains("كم المبلغ؟"))
        assertEquals("data:image/jpeg;base64,AQEB", parts.getJSONObject(1).getJSONObject("image_url").getString("url"))
        assertEquals("a later correction", content(bodies.single(), 2))
    }

    @Test fun noPictureWithoutTheTestHisConsentOrTheMessageThatSpeaksOfIt() {
        sent(blind, turn(), 200 to reply)
        sent(seeing.copy(shareAll = false), turn(), 200 to reply)
        sent(seeing.copy(sees = false), turn(), 200 to reply)
        sent(seeing, turn("another part of Eagle asks something else"), 200 to reply)
        runBlocking { provider(seeing, 200 to reply).ask(turn()) }   // outside his message
        assertEquals(5, bodies.size)
        bodies.forEach { assertEquals(0, pictures(it)) }
    }

    @Test fun aServiceThatRefusesThePicturesIsAskedWithTheWordsAlone() {
        assertEquals("75", sent(seeing, turn(), 400 to "no images here", 200 to reply))
        assertEquals(listOf(2, 0), bodies.map(::pictures))
        assertTrue((content(bodies[1], 1) as String).startsWith("User question: كم المبلغ؟"))
    }

    @Test fun anOutageOrAPlainRefusalIsNotAskedTwice() {
        assertTrue(runCatching { sent(seeing, turn(), 503 to "down") }.isFailure)
        assertTrue(runCatching { sent(blind, turn(), 400 to "bad") }.isFailure)
        assertEquals(2, bodies.size)
    }

    @Test fun aPictureIsCountedByWhatItIsAndNotByTheLettersThatCarryIt() {
        val body = JSONObject().put("max_tokens", 0).put("messages", JSONArray().put(JSONObject().put("role", "user")
            .put("content", ModelExam.parts("x", listOf("data:image/jpeg;base64," + "A/".repeat(500_000))))))
        assertTrue(ProviderTurn.tokens(body) in 6_000..7_000)
        assertTrue(seeing.mostMicros(body) in 6_000..7_000)
        assertFalse(SentPictures.strip(JSONObject("""{"messages":[{"role":"user","content":"words"}]}""")))
    }
}
