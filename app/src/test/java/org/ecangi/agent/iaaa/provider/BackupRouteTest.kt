package org.ecangi.agent.iaaa.provider

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.ecangi.agent.iaaa.GeminiFallbackProvider
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.NativeToolCall
import org.ecangi.agent.iaaa.ProviderFailure
import org.ecangi.agent.iaaa.cognitive.DeepThinking
import org.ecangi.agent.iaaa.deepmemory.DeepMemory
import org.ecangi.agent.iaaa.selfcheck.SelfCheckBoundary
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.UnknownHostException

class BackupRouteTest {
    private class Fake(val act: () -> ModelTurn) : LLMProvider {
        val seen = mutableListOf<Pair<String, Int>>()
        override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
            seen += messages.toString() to tools.length()
            return act()
        }
    }
    private val tools = JSONArray("""[{"type":"function","function":{"name":"t"}}]""")
    private val talk = JSONArray().put(JSONObject().put("role", "system")
        .put("content", "- lives in Jounieh\n" + DeepMemory.MARKER))
        .put(JSONObject().put("role", "user").put("content", "What is on my calendar?"))
        .put(JSONObject().put("role", "tool").put("tool_call_id", "c").put("content", "dentist at 5pm"))
    private val call = ModelTurn(null, listOf(NativeToolCall("1", "t", "{}")))
    private fun dead(message: String = "DeepSeek HTTP 402") = Fake { throw IOException(message) }
    private var geminiCalls = 0
    private fun wrapper(primary: LLMProvider, route: BackupRoute?, online: Boolean = true) = GeminiFallbackProvider(
        primary, { geminiCalls++; """{"candidates":[{"content":{"parts":[{"text":"gemini"}]}}]}""" }, { true },
        route, { online })

    @Test fun withConsentTheBackupGetsMemoryToolResultsAndTools() = runBlocking {
        val backup = Fake { call }
        val turn = wrapper(dead(), BackupRoute("One", true, backup)).complete(talk, tools, "auto")
        assertEquals("t", turn.toolCalls.single().name)
        assertTrue(backup.seen.single().first.contains("Jounieh"))
        assertTrue(backup.seen.single().first.contains("dentist"))
        assertEquals(1, backup.seen.single().second)
        assertEquals(0, geminiCalls)
    }

    @Test fun withoutConsentItGetsNeitherMemoryNorToolResultsNorTools() = runBlocking {
        val backup = Fake { ModelTurn("hello") }
        val turn = wrapper(dead(), BackupRoute("One", false, backup)).complete(talk, tools, "auto")
        assertFalse(backup.seen.single().first.contains("Jounieh"))
        assertFalse(backup.seen.single().first.contains("dentist"))
        assertEquals(0, backup.seen.single().second)
        assertTrue(turn.content.orEmpty().contains("without tools"))
        assertTrue(backup.seen.single().first.contains("without web search or tools"))   // so it claims no action
    }

    @Test fun onceItTakesOverItFinishesTheRequest() = runBlocking {
        val primary = dead()
        val backup = Fake { call }
        val both = wrapper(primary, BackupRoute("One", true, backup))
        repeat(3) { both.complete(talk, tools, "auto") }
        assertEquals(1, primary.seen.size)
        assertEquals(3, backup.seen.size)
    }

    @Test fun behindHisOwnMainModelDeepSeekTakesOverOnAnyRefusal() = runBlocking {
        val deepSeek = Fake { ModelTurn("deepseek") }
        fun behind() = BackupRoute("DeepSeek", true, deepSeek, BackupRoute.Main.OWNERS_MODEL)
        val fine = Fake { ModelTurn("one") }
        assertEquals("one", wrapper(fine, behind()).complete(talk, tools, "auto").content)
        assertTrue(deepSeek.seen.isEmpty())
        val gone = dead("Backup HTTP 404: model removed")
        val both = wrapper(gone, behind())
        repeat(2) { assertTrue(both.complete(talk, tools, "auto").content.orEmpty().endsWith("deepseek")) }
        assertEquals(1, gone.seen.size)
        val page = wrapper(Fake { throw org.json.JSONException("a web page") }, behind())
        assertTrue(page.complete(talk, tools, "auto").content.orEmpty().endsWith("deepseek"))
    }

    @Test fun behindDeepSeekABadRequestOfOursIsNotHidden() = runBlocking {
        val backup = Fake { call }
        val e = runCatching { wrapper(dead("DeepSeek HTTP 400: bad"), BackupRoute("One", true, backup))
            .complete(talk, tools, "auto") }.exceptionOrNull()
        assertEquals("DeepSeek HTTP 400: bad", e?.message)
        assertTrue(backup.seen.isEmpty())
    }

    @Test fun aSelfCheckNeverReachesAnotherProvider() = runBlocking {
        val backup = Fake { call }
        val e = withContext(SelfCheckBoundary.Session()) { runCatching {
            wrapper(dead(), BackupRoute("One", true, backup)).complete(talk, tools, "auto") }.exceptionOrNull() }
        assertEquals("DeepSeek HTTP 402", e?.message)
        assertTrue(backup.seen.isEmpty())
    }

    @Test fun whenBothFailGeminiStillAnswersAndEagleSaysSo() = runBlocking {
        val turn = wrapper(dead(), BackupRoute("One", true, dead("Backup HTTP 500"))).complete(talk, tools, "auto")
        assertTrue(turn.content.orEmpty().startsWith(GeminiFallbackProvider.banner("en")))
    }

    @Test fun aReachedBudgetIsReportedAndNothingElseIsPaidInstead() = runBlocking {
        val stop = Fake { throw ProviderFailure.Unavailable("budget") }
        val e = runCatching { wrapper(dead(), BackupRoute("One", true, stop)).complete(talk, tools, "auto") }
            .exceptionOrNull()
        assertEquals("budget", e?.message)
        val backup = Fake { call }
        val own = runCatching { wrapper(stop, BackupRoute("One", true, backup)).complete(talk, tools, "auto") }
            .exceptionOrNull()
        assertEquals("budget", own?.message)
        assertTrue(backup.seen.isEmpty())
        assertEquals(0, geminiCalls)
    }

    @Test fun stopIsNeverTurnedIntoAnotherCall() = runBlocking {
        val route = BackupRoute("One", true, Fake { throw CancellationException("stop") })
        assertTrue(runCatching { route.attempt(talk, tools, "auto") }.exceptionOrNull() is CancellationException)
    }

    @Test fun deepSeeksOwnOutageIsToldApartFromNoInternet() = runBlocking {
        val gone = Fake { throw UnknownHostException("api.deepseek.com") }
        suspend fun answers(online: Boolean): Int {
            val both = wrapper(gone, BackupRoute("One", true, Fake { call }), online)
            return (1..4).count { runCatching { both.complete(talk, tools, "auto") }.isSuccess }
        }
        assertEquals(2, answers(online = true))    // short network drops are still retried first
        assertEquals(0, answers(online = false))
    }

    @Test fun depthIsNotClaimedForABackupAnswer() = runBlocking {
        val depth = DeepThinking()
        val route = BackupRoute("One", true, Fake { ModelTurn("x") })
        withContext(depth) { wrapper(dead(), route).complete(talk, tools, "auto") }
        assertEquals(DeepThinking.FALLBACK_MODEL, depth.achieved)
    }

    @Test fun theNoticeAppearsOnceAndStructuredRepliesStayIntact() {
        val notice = BackupRoute.notice("One", true, "ar")
        val once = BackupRoute.marked("{\"answer\":\"مرحبا\"}", notice)
        val twice = JSONObject(BackupRoute.marked(once, notice)).getString("answer")
        assertEquals("$notice\n\nمرحبا", twice)
        assertEquals("{\"items\":[]}", BackupRoute.marked("{\"items\":[]}", notice))
        assertEquals("[1]", BackupRoute.marked("[1]", notice))
        assertTrue(BackupRoute.notice("One", false, "fr").contains("sans outils"))
    }
}
