package org.ecangi.agent.iaaa.provider

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.ecangi.agent.iaaa.DeepSeekNativeProvider
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.NativeToolCall
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** MOD-14: a long conversation is answered without its oldest parts, never refused and never cut in silence. */
class ContextFitTest {
    private fun m(role: String, text: String) = JSONObject().put("role", role).put("content", text)
    private fun call(id: String) = JSONObject().put("role", "assistant").put("content",
        JSONObject.NULL).put("tool_calls", JSONArray()
        .put(JSONObject().put("id", id).put("type", "function").put("function",
            JSONObject().put("name", "read").put("arguments", "{}"))))
    private fun result(id: String, text: String) = m("tool", text).put("tool_call_id", id)
    private fun talk(turns: Int) = JSONArray().put(m("system", "RULES")).apply {
        repeat(turns) { put(m(if (it % 2 == 0) "user" else "assistant", "old $it " + "x".repeat(100))) }
        put(m("system", "Current device time: now")).put(m("user", "THE QUESTION"))
    }
    private fun texts(a: JSONArray) = (0 until a.length()).map { a.getJSONObject(it).optString("content") }

    @Test fun theOldestGoFirstAndHisQuestionAndTheRulesAlwaysStay() {
        val forms = ContextFit.shorter(talk(8))
        assertTrue(forms.size >= 3)
        forms.forEach { form ->
            assertEquals("RULES", texts(form).first()); assertEquals("THE QUESTION", texts(form).last())
            assertTrue(texts(form).any { it.startsWith("The oldest ") })
        }
        assertTrue(texts(forms.first()).none { it.startsWith("old 0") });
            assertTrue(texts(forms.first()).any { it.startsWith("old 7") })
        assertTrue("the last form keeps none of them", texts(forms.last()).none { it.startsWith("old ") })
        assertEquals(forms.map { it.toString().length }.sortedDescending(), forms.map { it.toString().length })
    }

    @Test fun longResultsOfEarlierStepsAreShortenedAndEveryCallKeepsItsAnswer() {
        val work = talk(0).put(call("a")).put(result("a", "A".repeat(5000))).put(call("b")).put(
            result("b", "B".repeat(5000)))
            .put(call("c")).put(result("c", "C".repeat(5000))).put(m("user", "Eagle's own correction"))
        val form = ContextFit.shorter(work).single()
        assertEquals(work.length(), form.length())
        assertTrue(texts(form)[4].length < 1000 && "shortened by Eagle" in texts(form)[4])
        assertEquals(5000, texts(form)[6].length); assertEquals(5000, texts(form)[8].length)
        assertTrue("THE QUESTION" in texts(form))
    }

    @Test fun nothingIsInventedWhenNothingMayGo() = assertEquals(0, ContextFit.shorter(talk(0)).size)

    @Test fun heIsToldAndAnActionIsNotMarked() = runBlocking {
        val sizes = mutableListOf<Int>()
        val turn = ContextFit.complete(talk(8), "ما الجواب؟") { sizes += it.length();
            if (it.length() > 6) throw RequestTooLarge() else ModelTurn("الجواب") }
        assertEquals(ContextFit.notice("ar") + "\n\nالجواب", turn.content)
        assertEquals(sizes.sortedDescending(), sizes)
        val acting = ContextFit.complete(talk(8), "x") {
            if (it.length() > 6) throw RequestTooLarge() else ModelTurn(null,
            listOf(NativeToolCall("1", "read", "{}"))) }
        assertEquals(null, acting.content)
        assertEquals("fits", ContextFit.complete(talk(8), "x") { ModelTurn("fits") }.content)
    }

    @Test fun aQuestionThatIsItselfTooLongIsStillRefusedHonestly() {
        assertThrows(RequestTooLarge::class.java) { runBlocking {
            ContextFit.complete(talk(4), "x") { throw RequestTooLarge() } } }
    }

    @Test fun theFirstProvidersOwnRefusalForLengthIsUnderstood() = runBlocking {
        var asked = 0
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            asked++
            val size = JSONObject(Buffer().apply { chain.request().body!!.writeTo(this) }.readUtf8()).getJSONArray(
            "messages").length()
            val long = size > 6
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(
                if (long) 400 else 200).message("x")
                .body((if (long) """{"error":{"message":"This model's maximum context length is 65536 tokens. However, you requested more","code":"invalid_request_error"}}"""
                    else """{"choices":[{"finish_reason":"stop","message":{"content":"short"}}]}""").toResponseBody()).build()
        }.build()
        val provider = DeepSeekNativeProvider({ "k" }, listOf("deepseek-flash", "deepseek-chat"), http)
        val turn = HandoffExecution.complete(provider, HandoffExecution.Request(talk(8), JSONArray(), "auto"),
            emptyList()) { error("no tool") }
        assertTrue(turn.content!!.endsWith("short") && turn.content!!.startsWith("⚠️"))
        assertTrue("the second model name is not tried for a length: $asked", asked <= 4)
    }

    @Test fun onlyALengthIsReadAsALength() {
        assertTrue(ContextFit.saysTooLong(413, "")); assertTrue(ContextFit.saysTooLong(400, """{"error":{"code":"context_length_exceeded"}}"""))
        assertFalse(ContextFit.saysTooLong(400, "bad temperature"));
            assertFalse(ContextFit.saysTooLong(500, "maximum context length"))
    }

    /**
     * A whole long page is the newest result itself: its end goes before any word of his, and his words go before its
     * heart.
     */
    @Test fun aVeryLongNewestResultIsCutBeforeHisWords() {
        val forms = ContextFit.shorter(talk(4).put(call("a")).put(result("a", "P".repeat(100_000)))).map(::texts)
        assertEquals(24_000, forms.first().last().count { it == 'P' })
        assertTrue(forms.first().any { it.startsWith("old 0") })
        assertEquals(8_000, forms.last().last().count { it == 'P' })
        assertTrue(forms.last().none { it.startsWith("old ") } && "THE QUESTION" in forms.last())
        assertEquals(listOf(24_000, 8_000), ContextFit.shorter(talk(0).put(call("a"))
            .put(result("a", "P".repeat(100_000)))).map { f -> texts(f).last().count { it == 'P' } })
    }

    @Test fun eachKindOfServiceSaysALengthInItsOwnWords() {
        listOf("""{"error":{"code":400,"message":"request (52000 tokens) exceeds the available context size (49152 tokens), try increasing it","type":"exceed_context_size_error"}}""",
            """{"error":{"code":400,"message":"The input token count (1100000) exceeds the maximum number of tokens allowed (1048576)."}}""",
            """{"error":{"type":"invalid_request_error","message":"prompt is too long: 210000 tokens > 200000 maximum"}}""")
            .forEach { assertTrue(it, ContextFit.saysTooLong(400, it)) }
        assertFalse(ContextFit.saysTooLong(400, "max_tokens exceeds the maximum number of output tokens"))
    }
}
