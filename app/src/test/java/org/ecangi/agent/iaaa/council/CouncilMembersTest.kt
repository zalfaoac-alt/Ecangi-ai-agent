package org.ecangi.agent.iaaa.council

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.DeepSeekKeyMissing
import org.ecangi.agent.iaaa.GeminiFallbackProvider
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelTurn
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException

class CouncilMembersTest {
    @Test fun theQuestionTravelsAloneWithNoMemoryOrTools() {
        var seen: JSONArray? = null; var tools: JSONArray? = null; var choice = ""
        val provider = object : LLMProvider {
            override suspend fun complete(messages: JSONArray, tools2: JSONArray, toolChoice: String): ModelTurn {
                seen = messages; tools = tools2; choice = toolChoice; return ModelTurn("answer")
            }
        }
        assertEquals("answer", runBlocking { CouncilMember.deepSeek(provider).ask("why?").text })
        assertEquals(2, seen!!.length()); assertEquals("why?", seen!!.getJSONObject(1).getString("content"))
        assertEquals(0, tools!!.length()); assertEquals("none", choice)
    }

    @Test fun deepSeekSpeaksForItselfNotThroughTheGeminiBackup() {
        var geminiAsked = false
        val primary = object : LLMProvider { override suspend fun complete(m: JSONArray, t: JSONArray,
            c: String): ModelTurn = throw IOException("HTTP 500") }
        val wrapped = GeminiFallbackProvider(primary, { geminiAsked = true; "{}" }, { true })
        val a = runBlocking { CouncilMember.answer(CouncilMember.deepSeek(wrapped), "q?") }
        assertFalse(a.ok); assertEquals("HTTP_500", a.error); assertFalse(geminiAsked)
    }

    @Test fun geminiRequestCarriesOnlyTheQuestion() {
        val body = JSONObject(CouncilMember.geminiBody("hello"))
        assertEquals("hello", body.getJSONArray("contents").getJSONObject(0).getJSONArray("parts").getJSONObject(
            0).getString("text"))
        assertEquals(1, body.getJSONArray("contents").length())
    }

    @Test fun failuresBecomeCodesThatCarryNoMessage() {
        assertEquals("NO_KEY", CouncilMember.codeOf(DeepSeekKeyMissing()))
        assertEquals("HTTP_429", CouncilMember.codeOf(IOException("HTTP 429 sk-secret")))
        assertEquals("NETWORK", CouncilMember.codeOf(IOException("reset")))
        assertEquals("FAILED", CouncilMember.codeOf(IllegalStateException("private text")))
        assertEquals("BUDGET", CouncilMember.codeOf(org.ecangi.agent.iaaa.spend.SpendMeter.BudgetReached("deepseek",
            "x")))
    }

    @Test fun anEmptyAnswerIsAFailureNotAnAnswer() {
        val a = runBlocking { CouncilMember.answer(CouncilMember.of("X") { "  " }, "q") }
        assertEquals("EMPTY", a.error); assertNull(a.text)
    }

    @Test fun cancellationIsNeverSwallowed() {
        try { runBlocking { CouncilMember.answer(CouncilMember.of("X") {
            throw kotlinx.coroutines.CancellationException("c") }, "q") }; fail() }
        catch (_: kotlinx.coroutines.CancellationException) { }
    }

    @Test fun aLongAnswerIsCutAndTheCutIsReported() {
        val a = runBlocking { CouncilMember.answer(CouncilMember.of("X") { "a".repeat(50) }, "q", limit = 10) }
        assertEquals(10, a.text!!.length); assertTrue(a.truncated); assertEquals(50, a.fullLength)
        assertFalse(runBlocking { CouncilMember.answer(CouncilMember.of("X") { "short" }, "q") }.truncated)
    }

    @Test fun aSlowMemberTimesOutInsteadOfHangingTheCouncil() {
        val a = runBlocking { CouncilMember.answer(CouncilMember.of("X") { kotlinx.coroutines.delay(10_000); "late" },
            "q", timeoutMs = 50) }
        assertEquals("TIMEOUT", a.error)
    }

    @Test fun theCouncilDoesNotTouchTheCallersDeepThinkingState() {
        val state = org.ecangi.agent.iaaa.cognitive.DeepThinking()
        var seen: Any? = "unset"
        runBlocking(state) {
            CouncilMember.answer(CouncilMember.of("X") {
                seen = kotlin.coroutines.coroutineContext[org.ecangi.agent.iaaa.cognitive.DeepThinking]; "ok" }, "q")
        }
        assertNotNull(seen); assertNotSame(state, seen)
    }

    @Test fun aProviderThatStoppedAtItsOutputLimitIsReported() {
        val provider = object : LLMProvider {
            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String) =
                ModelTurn("half an ans", finishReason = "length")
        }
        val a = runBlocking { CouncilMember.answer(CouncilMember.deepSeek(provider), "q?") }
        assertTrue(a.providerCut); assertFalse(a.truncated)
        assertTrue(CouncilMember.geminiCut("""{"candidates":[{"finishReason":"MAX_TOKENS"}]}"""))
        assertFalse(CouncilMember.geminiCut("""{"candidates":[{"finishReason":"STOP"}]}"""))
        assertFalse(CouncilMember.geminiCut("not json"))
    }
}
