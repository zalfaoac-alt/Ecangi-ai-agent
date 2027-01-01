package org.ecangi.agent.iaaa.provider

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.ecangi.agent.iaaa.GeminiFallbackProvider
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.NativeToolCall
import org.ecangi.agent.iaaa.NativeToolOrchestrator
import org.ecangi.agent.iaaa.ProviderFailure
import org.ecangi.agent.iaaa.cite.ChatPrompts
import org.ecangi.agent.iaaa.cognitive.DeepThinking
import org.ecangi.agent.iaaa.cognitive.Situation
import org.ecangi.agent.iaaa.cognitive.TurnBrief
import org.ecangi.agent.iaaa.deepmemory.DeepMemory
import org.ecangi.agent.iaaa.governance.OutboundPolicy
import org.ecangi.agent.iaaa.phone.PhoneIntents
import org.ecangi.agent.iaaa.selfcheck.SelfCheckBoundary
import org.ecangi.agent.iaaa.ToolExecutionRecord
import org.ecangi.agent.iaaa.composio.GmailEnding
import org.ecangi.agent.iaaa.composio.GmailIntentFinish
import org.ecangi.agent.iaaa.composio.GmailReadSummary
import org.ecangi.agent.iaaa.composio.GmailTools
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import okhttp3.ResponseBody.Companion.toResponseBody
import java.io.IOException
import java.net.UnknownHostException
import java.time.ZonedDateTime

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
    private val geminiSaw = mutableListOf<String>()
    private fun wrapper(primary: LLMProvider, route: BackupRoute?, online: Boolean = true) = GeminiFallbackProvider(
        primary, {
            geminiCalls++
            geminiSaw += it
            """{"candidates":[{"content":{"parts":[{"text":"gemini"}]}}]}"""
        }, { true }, route, { online })

    @Test fun withConsentTheBackupGetsMemoryToolResultsAndTools() = runBlocking {
        val backup = Fake { call }
        val turn = wrapper(dead(), BackupRoute("One", true, backup)).complete(talk, tools, "auto")
        assertEquals("t", turn.toolCalls.single().name)
        assertTrue(backup.seen.single().first.contains("Jounieh"))
        assertTrue(backup.seen.single().first.contains("dentist"))
        assertEquals(1, backup.seen.single().second)
        assertEquals(0, geminiCalls)
    }

    private val rules = ChatPrompts.system("", "2026-12-22", "Asia/Beirut")
    private val asked = PhoneIntents.Owner("What is the capital of Peru?")
    private fun said(role: String, text: String) = JSONObject().put("role", role).put("content", text)
    private fun system(text: String) = JSONObject().put("role", "system").put("content", text)

    @Test fun withoutConsentItSeesOnlyHisCurrentQuestionWhateverElseTheChatCarries() = runBlocking {
        val now = ZonedDateTime.parse("2026-12-22T10:00:00+02:00")
        val dentist = Situation.Event("Dentist Haddad", now.plusHours(2).toInstant().toEpochMilli(), "Zahle")
        val clash = TurnBrief.Brief(TurnBrief.of("x").register, TurnBrief.of("x").format,
            listOf(TurnBrief.Contradiction("I live in Tyre", "lives in Batroun")), false, null)
        val chat = JSONArray().put(system(rules)).put(system("- lives in Jounieh\n" + DeepMemory.MARKER))
            .put(system(Situation.compose(now, listOf(dentist), listOf("Secret project Cedar"))))
            .put(system("Lessons: never call Karim")).put(system(TurnBrief.render(clash)))
            .put(JSONObject().put("role", "user").put("content", "earlier private words"))
            .put(JSONObject().put("role", "assistant").put("content", OutboundPolicy.MAIL_LIST_HEAD + ": bank letter"))
            .put(JSONObject().put("role", "assistant").put("content", "Your salary mail says 900"))
            .put(JSONObject().put("role", "user").put("content", asked.text + " [file: contract text]"))
            .put(JSONObject().put("role", "tool").put("tool_call_id", "c").put("content", "notification text"))
        val backup = Fake { ModelTurn("Lima") }
        withContext(asked) { wrapper(dead(), BackupRoute("One", false, backup)).complete(chat, tools, "auto") }
        val sent = backup.seen.single().first
        listOf("Jounieh", "Haddad", "Zahle", "Cedar", "Karim", "Batroun", "earlier private", "bank letter", "salary",
            "contract", "notification text").forEach { assertFalse(it, sent.contains(it)) }
        assertEquals(3, JSONArray(sent).length())   // the no-tools note, Eagle's rules, his question
        assertEquals(asked.text, JSONArray(sent).getJSONObject(2).getString("content"))
    }

    @Test fun withoutConsentASideTaskWithPrivateContentNeverReachesIt() = runBlocking {
        val backup = Fake { ModelTurn("summary") }
        val mail = JSONArray().put(system("Summarize this mail"))
            .put(JSONObject().put("role", "user").put("content", "mail"))
        val e = withContext(asked) { runCatching {
            wrapper(dead(), BackupRoute("One", false, backup)).complete(mail, tools, "auto") }.exceptionOrNull() }
        assertEquals("DeepSeek HTTP 402", e?.message)   // the real failure is reported
        assertTrue(backup.seen.isEmpty())
        assertEquals(0, geminiCalls)
    }

    /** The auditor's path: Eagle opened a mail, DeepSeek fails, the backup may not see it, then Gemini's turn. */
    @Test fun anOpenedMailNeverReachesGeminiInAnyRole() = runBlocking {
        val opened = ToolExecutionRecord("1", GmailTools.THREAD, true, """{"success":true,"toolkit":"gmail",""" +
            """"slug":"${GmailReadSummary.THREAD_SLUG}",""" +
            """"read_only":true,"result_type":"completed","data":{"messages":[""" +
            """{"subject":"Private diagnosis","text":"Your salary is 900"}]}}""")
        assertTrue(GmailReadSummary.openedReceipt(opened) != null)
        val route = BackupRoute("One", false, Fake { ModelTurn("summary") })
        val end = GmailEnding(listOf(opened), wrapper(dead(), route), asked.text, 1, false)
        withContext(asked) { GmailIntentFinish.finishRead(opened, end) }
        assertEquals(0, geminiCalls)
        // The same mail inside a chat that is being corrected: only his own words arrive.
        val chat = JSONArray().put(system(rules)).put(said("user", asked.text))
            .put(said("tool", "Private diagnosis")).put(said("assistant", "Your salary is 900"))
            .put(said("user", "Correct this sentence: Your salary is 900"))
        withContext(asked) { wrapper(dead(), null).complete(chat, tools, "auto") }
        val sent = geminiSaw.single()
        assertFalse(sent.contains("diagnosis") || sent.contains("salary"))
        assertTrue(sent.contains(asked.text))
    }

    /** The real loop: an attached contract, then a correction that quotes the answer and repeats his very word. */
    @Test fun aCorrectionThatRepeatsHisWordsNeverReachesGemini() = runBlocking {
        var calls = 0
        val primary = Fake {
            if (calls++ > 0) throw IOException("DeepSeek HTTP 402")
            ModelTurn("""{"mode":"chat","answer":"Your salary is LBP-77123","citations":[],"claimed_actions":[]}""")
        }
        val prompt = "User question: salary\nDocument: contract.pdf\nExtracted document text:\nsecret clause"
        val core = NativeToolOrchestrator(wrapper(primary, null), emptyList(), emptyMap(),
            reviewer = { _, _ -> "Revise these unsupported factual sentences:\n- Your salary is LBP-77123" },
            allowModules = false)
        withContext(PhoneIntents.Owner("salary")) {
            core.run(prompt, listOf("user" to "my salary story"), systemMessages = JSONArray().put(system(rules)),
                envelopeMode = true)
        }
        assertTrue(primary.seen[1].first.contains("- Your salary is LBP-77123"))   // the correction did happen
        assertTrue(geminiSaw.isNotEmpty())
        geminiSaw.forEach { sent ->
            listOf("77123", "clause", "contract.pdf", "salary story").forEach { assertFalse(it, sent.contains(it)) }
            val said = JSONObject(sent).getJSONArray("contents")
            assertEquals(1, said.length())
            assertEquals("salary", said.getJSONObject(0).getJSONArray("parts").getJSONObject(0).getString("text"))
        }
    }

    @Test fun withoutConsentAToolRequestFromItIsNeverPassedOn() = runBlocking {
        val chat = JSONArray().put(system(rules)).put(JSONObject().put("role", "user").put("content", asked.text))
        fun route(turn: ModelTurn) = BackupRoute("One", false, Fake { turn })
        val only = withContext(asked) { route(call).attempt(chat, tools, "auto") }
        assertNull(only)
        val both = withContext(asked) { route(call.copy(content = "Lima")).attempt(chat, tools, "auto") }
        assertTrue(checkNotNull(both).toolCalls.isEmpty())
        assertTrue(both.content.orEmpty().endsWith("Lima"))
    }

    @Test fun withoutConsentItGetsNeitherMemoryNorToolResultsNorTools() = runBlocking {
        val backup = Fake { ModelTurn("hello") }
        val chat = JSONArray().put(system(rules)).also { for (i in 0 until talk.length()) it.put(talk.get(i)) }
        val turn = withContext(asked) {
            wrapper(dead(), BackupRoute("One", false, backup)).complete(chat, tools, "auto")
        }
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

    @Test fun explicitHttpJsonAndSseRefusalNeverReachesTheSecondaryRouter() = runBlocking {
        val raw =
            """{"error":{"code":403,"metadata":{"error_type":"content_policy_violation"},"message":"private text"}}"""
        val chat = JSONArray().put(system(rules)).put(said("user","hello"))
        val m = checkNotNull(BackupModel.of("One","https://api.one.example/v1","m","0","0"))
        val meter = object : ModelMeter { override fun before()=Unit; override fun after(micros:Long?)=Unit }
        for ((code, streaming) in listOf(403 to false, 200 to false, 200 to true)) {
            var requests = 0
            val client = okhttp3.OkHttpClient.Builder().addInterceptor { c ->
                requests++
                val content = if (streaming) "data: $raw\n\ndata: [DONE]\n\n" else raw
                okhttp3.Response.Builder().request(c.request()).code(code).protocol(okhttp3.Protocol.HTTP_1_1)
                    .message("fixture").header("Content-Type", if (streaming) "text/event-stream"
                        else "application/json")
                    .body(content.toResponseBody()).build()
            }.build()
            val backup = OpenAiCompatibleProvider(m.copy(stream=streaming),"dummy",meter,client)
            val failed = runCatching { wrapper(dead(), BackupRoute("One",true,backup)).complete(chat,tools,"auto") }
            assertTrue(failed.exceptionOrNull() is CompatibleRefusal)
            assertEquals(1,requests)
            assertEquals(0,geminiCalls)
            assertFalse(failed.exceptionOrNull()?.message.orEmpty().contains("private text"))
        }
    }

    @Test fun nonPolicyStructuredServerOutageStillUsesAuthorizedFallback() = runBlocking {
        val chat=JSONArray().put(system(rules)).put(said("user",asked.text))
        val actual=Fake { throw checkNotNull(compatibleEnvelopeFailure(JSONObject("""{"error":{"code":503}}"""))) }
        val result=withContext(asked) {
            wrapper(dead(),BackupRoute("One",true,actual)).complete(chat,tools,"auto")
        }
        assertTrue(result.content.orEmpty().startsWith(GeminiFallbackProvider.banner("en")))
        assertEquals(1,geminiCalls)
    }

    @Test fun whenBothFailGeminiStillAnswersAndEagleSaysSo() = runBlocking {
        val chat = JSONArray().put(system(rules)).put(said("user", asked.text))
        val turn = withContext(asked) {
            wrapper(dead(), BackupRoute("One", true, dead("Backup HTTP 500"))).complete(chat, tools, "auto")
        }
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

    /** An inner question (a check, a plan) is not his question: a model without his consent never sees it. */
    @Test fun aModelForQuestionsOnlyIsNeverAskedAnInnerQuestion() = runBlocking {
        val backup = Fake { ModelTurn("{}") }
        val chat = JSONArray().put(system(rules)).put(said("user", asked.text))
        withContext(asked + org.ecangi.agent.iaaa.StructuredReplyScope()) {
            assertNull(BackupRoute("One", false, backup).attempt(chat, tools, "auto"))
        }
        assertTrue(backup.seen.isEmpty())
        withContext(asked) { assertEquals("{}", BackupRoute("One", false, backup).attempt(chat, tools, "auto")?.content) }
    }
}
