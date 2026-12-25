package org.ecangi.agent.iaaa.provider

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import okhttp3.mockwebserver.MockResponse
import org.ecangi.agent.GroqKeyStore
import org.ecangi.agent.iaaa.GeminiFallbackProvider
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelProviderFactory
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.NativeToolOrchestrator
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.NativeToolCall
import org.ecangi.agent.iaaa.ToolDefinition
import org.ecangi.agent.iaaa.ToolPermission
import org.ecangi.agent.iaaa.cite.ChatPrompts
import org.ecangi.agent.iaaa.cognitive.DeepThinking
import org.ecangi.agent.iaaa.phone.PhoneIntents
import org.ecangi.agent.iaaa.provider.ProviderWorld.Companion.model
import org.ecangi.agent.iaaa.provider.ProviderWorld.Companion.talk
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException
import java.net.UnknownHostException

/**
 * The owner's order of 25 December 2026: the change from one provider to another. Each test is a moment in which his
 * conversation or task must go on although the service behind it changes.
 */
class ProviderSwitchTest {
    @get:Rule val folder = TemporaryFolder()
    private lateinit var world: ProviderWorld
    private val registry get() = DynamicProviderRegistry(world.phone)

    @Before fun start() { world = ProviderWorld(folder.root) }
    @After fun stop() = world.close()

    private suspend fun ready(name: String) = checkNotNull(registry.qualify(
        registry.add(model(name), "key-$name", paid = false), ModelExam.Result.PASSED, share = true))

    private suspend fun ask(text: String = "hello") =
        FreeProviderRuntime.route(world.phone).attempt(talk(text), JSONArray(), "auto")?.content

    /** In the village: no network for a while, then it is back. */
    @Test fun aPhoneWithoutNetworkIsNotAFailureOfItsProviders() = runBlocking {
        ready("one"); ready("two")
        FreeProviderPolicy(world.phone).enable(true)
        ProviderWire.network = false
        world.onTheWay = { throw UnknownHostException("no network") }
        repeat(5) { assertTrue(runCatching { ask() }.exceptionOrNull() is IOException) }
        ProviderWire.network = true
        world.onTheWay = {}
        assertEquals("the first message after it", "ok", runCatching { ask() }.getOrElse { it.message })
    }

    private fun tool(name: String) =
        JSONObject().put("type", "function").put("function", JSONObject().put("name", name))
    private val tools = JSONArray().put(tool("web_search")).put(tool("calendar_create"))
    /** One change was made and confirmed; the task goes on. */
    private val searched = talk().put(JSONObject().put("role", "assistant").put("tool_calls",
        JSONArray().put(JSONObject().put("id", "s1")
            .put("function", JSONObject().put("name", "calendar_create").put("arguments", "{}")))))
        .put(JSONObject().put("role", "tool").put("tool_call_id", "s1").put("content", "done"))

    private fun fake(answer: (JSONArray) -> ModelTurn) = object : LLMProvider {
        override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String) = answer(tools)
    }

    @Test fun aTaskRunningOnThePaidPrimaryIsNotPulledBackInTheMiddle() = runBlocking {
        var free = false
        val seen = mutableListOf<Int>()
        val one = FreeFirstRoute.Candidate("free", { free }, fake { seen += it.length(); ModelTurn("free") },
            FreeFirstRoute.Routing("free", dynamic = true))
        val route = FreeFirstRoute({ true }, { true }, { emptyList() }, { "none" }, dynamicCandidates = { listOf(one) })
        assertEquals("the paid primary begins", null, route.attempt(talk(), tools, "auto"))
        free = true
        assertEquals("and goes on, with all its tools", null, route.attempt(searched, tools, "auto"))
        assertEquals(emptyList<Int>(), seen)
        assertEquals("the next message is free again", "free",
            FreeFirstRoute({ true }, { true }, { emptyList() }, { "none" }, dynamicCandidates = { listOf(one) })
                .attempt(talk(), tools, "auto")?.content)
    }

    /** Nothing was changed yet, so nothing can be repeated: the next service gets every tool of the task. */
    @Test fun aTaskThatOnlyReadSoFarKeepsAllItsToolsAfterTheSwitch() = runBlocking {
        fun own(name: String, answer: String) = object : NativeTool {
            override val definition = ToolDefinition(name, name, JSONObject("""{"type":"object"}"""))
            override suspend fun execute(arguments: JSONObject) = answer
        }
        var firstCalls = 0
        val offered = mutableListOf<List<String>>()
        fun provider(answer: (JSONArray) -> ModelTurn) = fake(answer)
        val first = provider {
            if (++firstCalls == 1) ModelTurn(null, listOf(NativeToolCall("a1", "arithmetic", "{\"n\":1}")))
            else throw CompatibleHttpError(429, true, true)
        }
        val second = provider { given ->
            offered += (0 until given.length()).map {
                given.getJSONObject(it).getJSONObject("function").getString("name") }
            when {
                offered.size == 1 && "remember" in offered.first() ->
                    ModelTurn(null, listOf(NativeToolCall("b1", "remember", "{\"value\":\"42\"}")))
                offered.size > 1 -> ModelTurn("saved")
                else -> ModelTurn("I have no tool to save it")
            }
        }
        val route = DynamicProviderRoute({ true }, { false }, {
            listOf(FreeFirstRoute.Candidate("first", { true }, first),
                FreeFirstRoute.Candidate("second", { true }, second)) }, { "none" })
        val answer = NativeToolOrchestrator(object : LLMProvider {
            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String) =
                checkNotNull(route.attempt(messages, tools, toolChoice))
        }, listOf(own("arithmetic", "{\"result\":42}"), own("remember", "{\"status\":\"saved\",\"id\":\"x\"}")),
            mapOf("arithmetic" to ToolPermission.READ_ONLY, "remember" to ToolPermission.APPROVAL_REQUIRED),
            allowModules = false).run("Calculate it, then remember it.")
        assertEquals(listOf("arithmetic", "remember"), answer.toolResults.map { it.name })
        assertEquals("the service that began the change goes on with all tools", 2, offered[1].size)
    }

    @Test fun aFreeServiceThatHangsIsLeftForTheNextFreeOne() = runBlocking {
        fun free(name: String, answer: () -> ModelTurn) = FreeFirstRoute.Candidate(name, { true }, fake { answer() },
            FreeFirstRoute.Routing(name, dynamic = true))
        for (failure in listOf(java.net.SocketTimeoutException("timeout"), IOException("connection reset"),
            CompatibleHttpError(400), CompatibleHttpError(413), CompatibleHttpError(500, embedded = true))) {
            val pool = listOf(free("hangs") { throw failure }, free("ready") { ModelTurn("ok") })
            val route = FreeFirstRoute({ true }, { false }, { emptyList() }, { "none" }, dynamicCandidates = { pool })
            assertEquals("$failure", "ok",
                runCatching { route.attempt(talk(), tools, "auto")?.content }.getOrElse { it.message })
        }
    }

    private val limited = object : LLMProvider {
        override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn =
            OpenAiCompatibleProvider(model("small", "https://small.example/v1", "m").copy(contextLimit = 1024), "k",
                object : ModelMeter { override fun before() = Unit; override fun after(micros: Long?) = Unit })
                .complete(messages, tools, toolChoice)
    }
    private val long = "word ".repeat(4000).trim()
    private val chat get() = JSONArray().put(JSONObject().put("role", "system")
        .put("content", ChatPrompts.system("", "2026-12-25", "Asia/Beirut"))).put(talk(long).getJSONObject(0))
    private suspend fun answer(primary: LLMProvider, route: BackupRoute) =
        withContext(PhoneIntents.Owner(long)) {
            runCatching {
                GeminiFallbackProvider(primary, { """{"candidates":[{"content":{"parts":[{"text":"gemini"}]}}]}""" },
                    { true }, route) { true }.complete(chat, JSONArray(), "auto").content.orEmpty()
            }.getOrElse { it.message.orEmpty() }
        }

    @Test fun aRequestTooLongForOneModelGoesToTheOther() = runBlocking {
        val dead = fake { throw IOException("DeepSeek HTTP 402") }
        assertTrue("the backup cannot take it, Gemini answers",
            "gemini" in answer(dead, BackupRoute("small", true, limited)))
        val deepSeek = BackupRoute("DeepSeek", true, fake { ModelTurn("deep answer") }, BackupRoute.Main.OWNERS_MODEL)
        assertTrue("his own main model cannot take it, DeepSeek answers", "deep answer" in answer(limited, deepSeek))
    }

    @Test fun aLongConversationIsNotKeptFromAModelThatHasRoomForIt() = runBlocking {
        val roomy = checkNotNull(registry.qualify(registry.add(model("roomy").copy(contextLimit = 32_768), "key-r",
            paid = false), ModelExam.Result.PASSED, share = true))
        FreeProviderPolicy(world.phone).enable(true)
        assertTrue(roomy.eligible)
        assertEquals("ok", runCatching { ask("A usual sentence of his talk. ".repeat(1500)) }.getOrElse { it.message })
    }

    /** Servers of one's own often send no id, or the same one in every round. */
    @Test fun aServiceThatNumbersItsToolCallsAnewEachRoundFinishesTheTask() = runBlocking {
        var round = 0
        world.chat = {
            round++
            if (round <= 2) MockResponse().setBody("""{"choices":[{"finish_reason":"tool_calls","message":{"tool_calls":[
                {"id":"${if (round == 1) "" else "backup_0"}","type":"function","function":{"name":"look",
                "arguments":"{\"n\":$round}"}}]}}],"usage":{"cost":0}}""") else world.says("finished")
        }
        val provider = OpenAiCompatibleProvider(model("own", "https://own.example/v1", "m"), "k",
            object : ModelMeter { override fun before() = Unit; override fun after(micros: Long?) = Unit })
        val look = object : NativeTool {
            override val definition = ToolDefinition("look", "Looks", JSONObject("""{"type":"object"}"""))
            override suspend fun execute(arguments: JSONObject) = "seen " + arguments.getInt("n")
        }
        val result = runCatching { NativeToolOrchestrator(provider, listOf(look),
            mapOf("look" to ToolPermission.READ_ONLY)).run("Look twice", systemMessages = JSONArray()).text }
        assertEquals("finished", result.getOrElse { it.message })
    }

    /** DeepSeek asks for the reasoning field on every earlier assistant turn once a request offers tools. */
    @Test fun deepThinkingAcceptsAConversationThatOthersAnswered() {
        val body = JSONObject().put("tools", tools).put("messages", JSONArray()
            .put(JSONObject().put("role", "user").put("content", "first"))
            .put(JSONObject().put("role", "assistant").put("content", "answered by another service"))
            .put(JSONObject().put("role", "user").put("content", "second")))
        val messages = DeepThinking.decorate(body).getJSONArray("messages")
        assertTrue(messages.getJSONObject(1).has("reasoning_content"))
        assertTrue(!messages.getJSONObject(0).has("reasoning_content"))
    }

    @Test fun aServiceThatHangsRestsWhileTheOthersAnswer() = runBlocking {
        val one = ready("one"); val two = ready("two")
        registry.observe(one) { it.copy(estimateMillis = 1) }
        registry.observe(two) { it.copy(estimateMillis = 100_000) }
        FreeProviderPolicy(world.phone).enable(true)
        var hangs = 0
        world.chat = { if (it.key == "key-one") { hangs++; MockResponse().setSocketPolicy(
            okhttp3.mockwebserver.SocketPolicy.DISCONNECT_AFTER_REQUEST) } else null }
        repeat(3) { assertEquals("ok", ask()) }
        assertEquals("he waits for it once, not at every message", 1, hangs)
    }

    @Test fun whenHisPaidBalanceEndsInATaskAFreeServiceFinishesIt() = runBlocking {
        for ((failure, tries) in listOf("DeepSeek HTTP 402" to 1, "DeepSeek HTTP 503" to 3)) {
            var free = false
            var paid = 0
            val one = FreeFirstRoute.Candidate("one", { free }, fake { ModelTurn("done by one") },
                FreeFirstRoute.Routing("one", dynamic = true))
            val chat = GeminiFallbackProvider(fake { error("not the way of this chat") }, { "" }, { false })
            chat.freeFirst = FreeFirstRoute({ true }, { true }, { emptyList() }, { "none" }, { listOf(one) })
            chat.freePaidPrimary = fake { if (paid++ == 0) ModelTurn("begun") else throw IOException(failure) }
            assertEquals("begun", chat.complete(talk(), tools, "auto").content)
            free = true
            repeat(tries - 1) {
                assertEquals("a short failure is waited for", failure,
                    runCatching { chat.complete(searched, tools, "auto") }.exceptionOrNull()?.message)
            }
            assertTrue(chat.complete(searched, tools, "auto").content.orEmpty().endsWith("done by one"))
        }
    }

    @Test fun aPaidRequestIsNotSentTwiceWhenTheNetworkGoes() {
        val lost = IOException("reset")
        ProviderWire.network = false
        assertTrue(ProviderWire.offline(world.phone, lost))
        assertEquals(lost, ProviderWire.meaning(offline = true, free = false, failure = lost))
        assertTrue(ProviderWire.meaning(offline = true, free = true, failure = lost) is PhoneOffline)
        assertTrue(ProviderWire.meaning(offline = true, free = false, failure = ProviderNotDispatched())
            is PhoneOffline)
        assertTrue("an answer of the service is no lost network",
            !ProviderWire.offline(world.phone, CompatibleHttpError(503)))
    }

    @Test fun aFreeAccountThatReportedAChargeStandsAsideForTheOthers() = runBlocking {
        val one = ready("one"); val two = ready("two")
        registry.observe(one) { it.copy(estimateMillis = 1) }
        registry.observe(two) { it.copy(estimateMillis = 100_000) }
        FreeProviderPolicy(world.phone).enable(true)
        world.chat = { if (it.key == "key-one") world.says("charged", cost = 0.01) else null }
        assertTrue("the charge itself is told at once", runCatching { ask() }.isFailure)
        assertEquals("ok", ask())
        assertEquals(1, world.chats.count { it.key == "key-one" })
    }

    @Test fun theDeepSeekKeyIsNeverSentToAnotherService() = runBlocking {
        GroqKeyStore(world.phone, "deepseek").save("key-deep")
        ready("one")
        FreeProviderPolicy(world.phone).enable(true)
        val chat = ModelProviderFactory.create(world.phone, freeFirstChat = true)
        assertTrue(chat.complete(talk(), JSONArray(), "auto").content.orEmpty().endsWith("ok"))
        assertTrue(world.chats.isNotEmpty() && world.seen.none { it.key == "key-deep" })
    }
}
