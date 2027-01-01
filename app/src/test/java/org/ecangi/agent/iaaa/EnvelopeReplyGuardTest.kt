package org.ecangi.agent.iaaa

import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EnvelopeReplyGuardTest {
    private class Scripted(private val reply: () -> ModelTurn) : LLMProvider {
        val seen = mutableListOf<JSONArray>()
        override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
            seen += messages
            assertEquals("none", toolChoice)
            assertEquals(0, tools.length())
            return reply()
        }
    }
    private val base = JSONArray().put(JSONObject().put("role", "system").put("content", "S"))
    private companion object { const val BROKEN = "{\"mode\":\"chat\",\"answer\":\"cut" }
    private val good = """{"mode":"chat","answer":"Hello!","citations":[]}"""

    @Test fun validEnvelopeMakesNoExtraCall() = runBlocking {
        val p = Scripted { error("must not be called") }
        assertEquals(EnvelopeReplyGuard.Kept(good, 0), EnvelopeReplyGuard.ensure(p, base, good))
        assertTrue(p.seen.isEmpty())
    }

    @Test fun freeTextIsAFinishedAnswerAndNeedsNoCall() = runBlocking {
        val p = Scripted { error("must not be called") }
        val kept = EnvelopeReplyGuard.ensure(p, base, "Hello there")
        assertEquals("Hello there", JSONObject(kept.text).getString("answer"))
        assertEquals(0, kept.extraRounds)
    }

    @Test fun aBrokenFormGetsExactlyOneCorrection() = runBlocking {
        val p = Scripted { ModelTurn(good, finishReason = "stop") }
        assertEquals(EnvelopeReplyGuard.Kept(good, 1), EnvelopeReplyGuard.ensure(p, base, BROKEN))
        assertEquals(1, p.seen.size)
        val sent = p.seen.single()
        assertEquals(3, sent.length())
        assertEquals(BROKEN, sent.getJSONObject(1).getString("content"))
        assertTrue(sent.getJSONObject(2).getString("content").contains("reason: json_parse_failed"))
        assertEquals(1, base.length())
    }

    @Test fun truncatedCorrectionBecomesTruncationMarker() = runBlocking {
        val p = Scripted { ModelTurn("{\"mode\":", finishReason = "length") }
        assertEquals(AnswerSourceFlow.RESPONSE_TRUNCATED_MARKER, EnvelopeReplyGuard.ensure(p, base, BROKEN).text)
    }

    @Test fun toolCallsOrBlankOrErrorKeepOriginalText() = runBlocking {
        val tool = Scripted { ModelTurn(null, listOf(NativeToolCall("1", "web_search", "{}")),
            finishReason = "tool_calls") }
        assertEquals(BROKEN, EnvelopeReplyGuard.ensure(tool, base, BROKEN).text)
        val blank = Scripted { ModelTurn("   ", finishReason = "stop") }
        assertEquals(BROKEN, EnvelopeReplyGuard.ensure(blank, base, BROKEN).text)
        val failing = Scripted { throw java.io.IOException("offline") }
        assertEquals(EnvelopeReplyGuard.Kept(BROKEN, 1), EnvelopeReplyGuard.ensure(failing, base, BROKEN))
    }
}
