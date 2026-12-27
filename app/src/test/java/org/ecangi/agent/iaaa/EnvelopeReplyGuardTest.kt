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
    private val good = """{"mode":"chat","answer":"Hello!","citations":[]}"""

    @Test fun validEnvelopeMakesNoExtraCall() = runBlocking {
        val p = Scripted { error("must not be called") }
        assertEquals(EnvelopeReplyGuard.Kept(good, 0), EnvelopeReplyGuard.ensure(p, base, good))
        assertTrue(p.seen.isEmpty())
    }

    @Test fun invalidReplyGetsExactlyOneCorrection() = runBlocking {
        val p = Scripted { ModelTurn(good, finishReason = "stop") }
        assertEquals(EnvelopeReplyGuard.Kept(good, 1), EnvelopeReplyGuard.ensure(p, base, "Hello there"))
        assertEquals(1, p.seen.size)
        val sent = p.seen.single()
        assertEquals(3, sent.length())
        assertEquals("Hello there", sent.getJSONObject(1).getString("content"))
        assertTrue(sent.getJSONObject(2).getString("content").contains("reason: no_json_object"))
        assertEquals(1, base.length())
    }

    @Test fun truncatedCorrectionBecomesTruncationMarker() = runBlocking {
        val p = Scripted { ModelTurn("{\"mode\":", finishReason = "length") }
        assertEquals(AnswerSourceFlow.RESPONSE_TRUNCATED_MARKER, EnvelopeReplyGuard.ensure(p, base, "x").text)
    }

    @Test fun toolCallsOrBlankOrErrorKeepOriginalText() = runBlocking {
        val tool = Scripted { ModelTurn(null, listOf(NativeToolCall("1", "web_search", "{}")),
            finishReason = "tool_calls") }
        assertEquals("plain", EnvelopeReplyGuard.ensure(tool, base, "plain").text)
        val blank = Scripted { ModelTurn("   ", finishReason = "stop") }
        assertEquals("plain", EnvelopeReplyGuard.ensure(blank, base, "plain").text)
        val failing = Scripted { throw java.io.IOException("offline") }
        assertEquals(EnvelopeReplyGuard.Kept("plain", 1), EnvelopeReplyGuard.ensure(failing, base, "plain"))
    }
}
