package org.ecangi.agent.iaaa.provider

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import okhttp3.mockwebserver.MockResponse
import org.ecangi.agent.GroqKeyStore
import org.ecangi.agent.iaaa.DeepSeekKeyMissing
import org.ecangi.agent.iaaa.GeminiFallbackProvider
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelProviderFactory
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.ProviderFailure
import org.ecangi.agent.iaaa.cite.ChatPrompts
import org.ecangi.agent.iaaa.phone.PhoneIntents
import org.ecangi.agent.iaaa.provider.ProviderWorld.Companion.model
import org.ecangi.agent.iaaa.provider.ProviderWorld.Companion.talk
import org.ecangi.agent.iaaa.spend.SpendMeter
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException

/** The owner's decision of 25 December 2026: his paid primary is the base, then the free services; and his button. */
class ProviderModeTest {
    @get:Rule val folder = TemporaryFolder()
    private lateinit var world: ProviderWorld
    private val registry get() = DynamicProviderRegistry(world.phone)
    private val policy get() = FreeProviderPolicy(world.phone)
    private var paidCalls = 0
    private var paid: () -> ModelTurn = { ModelTurn("paid") }
    private var gemini = 0
    private var backup: BackupRoute? = null

    @Before fun start() { world = ProviderWorld(folder.root); PrimaryRest.shared.over() }
    @After fun stop() { PrimaryRest.shared.over(); world.close() }

    private suspend fun ready(name: String, share: Boolean = true, price: String = "0") = registry.qualify(registry.add(
        model(name, price = price), "key-$name", paid = price != "0"), ModelExam.Result.PASSED, share = share)

    /** One message of his: a new chain of providers, as in the app. */
    private fun chat() = GeminiFallbackProvider(object : LLMProvider {
        override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
            paidCalls++
            return paid()
        }
    }, { gemini++; """{"candidates":[{"content":{"parts":[{"text":"gemini"}]}}]}""" }, { true }, backup, { true })
        .also {
            it.freeFirst = FreeProviderRuntime.route(world.phone)
            it.paidFirst = FreeChatRoutes.paidFirst(world.phone)
            it.told = told
        }
    private val said = mutableListOf<String>()
    private var shown = true
    private val told = object : ServiceTold {
        override fun moving(cause: Throwable): Boolean { said += "moving after ${world.chats.size}"; return shown }
        override fun stopped(cause: Throwable, freeAsked: Boolean): Throwable =
            cause.also { if (it is SpendMeter.BudgetReached) said += "stopped, free asked: $freeAsked" }
        override fun answered(name: String) { said += "answered: $name" }
        override fun why(cause: Throwable, language: String) = ""
    }

    private suspend fun say(chat: GeminiFallbackProvider = chat(), messages: JSONArray = conversation(),
                            tools: JSONArray = JSONArray()) = withContext(PhoneIntents.Owner("hello")) {
        runCatching { chat.complete(messages, tools, "auto").content.orEmpty() }.getOrElse { it.message.orEmpty() } }

    /** With Eagle's own opening, so that Gemini could be asked too where nothing forbids it. */
    private fun conversation() = JSONArray().put(JSONObject().put("role", "system")
        .put("content", ChatPrompts.system("", "2026-12-25", "Asia/Beirut"))).put(talk().getJSONObject(0))

    private fun budget(): Nothing = throw SpendMeter.BudgetReached(SpendMeter.DEEPSEEK, "budget reached")
    private val tools = JSONArray().put(JSONObject().put("type", "function")
        .put("function", JSONObject().put("name", "calendar_create")))
    private val changed = talk().put(JSONObject().put("role", "assistant").put("tool_calls", JSONArray().put(
        JSONObject().put("id", "c1").put("function",
            JSONObject().put("name", "calendar_create").put("arguments", "{}")))))
        .put(JSONObject().put("role", "tool").put("tool_call_id", "c1").put("content", "done"))

    @Test fun thePaidPrimaryAnswersAndNoFreeServiceIsAskedWhileItWorks() = runBlocking {
        ready("one")
        repeat(3) { assertEquals("paid", say()) }
        assertTrue(world.chats.isEmpty())
    }

    @Test fun aReachedBudgetOpensOnlyFreeServicesAlsoAfterARestart() = runBlocking {
        ready("one"); ready("costly", price = "1")
        backup = BackupRoute("paid backup", true, object : LLMProvider {
            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn =
                error("a second paid service") })
        paid = ::budget
        repeat(3) { assertTrue(say().endsWith("ok")) }
        assertEquals(setOf("key-one"), world.chats.map { it.key }.toSet())
        assertEquals("nor Gemini", 0, gemini)
        paid = { ModelTurn("paid") }
        assertEquals("a new month, or a higher budget", "paid", say())
    }

    @Test fun whenNoFreeServiceCanTheBudgetItselfIsTold() = runBlocking {
        paid = ::budget
        assertEquals("none is set up", "budget reached", say())
        ready("private", share = false)
        assertEquals("he did not allow his conversation there", "budget reached", say())
        ready("one"); ready("two")
        world.chat = { MockResponse().setResponseCode(503) }
        assertEquals("all are down", "budget reached", say())
        assertEquals(setOf("key-one", "key-two"), world.chats.map { it.key }.toSet())
        assertEquals(0, gemini)
    }

    /** "على أن يعلمني بداية": with notifications off, unattended work waits; the chat itself says it. */
    @Test fun workBehindHisBackDoesNotMoveWhenHisPhoneDidNotShowTheNotice() = runBlocking {
        ready("one")
        paid = ::budget
        shown = false
        val quiet = withContext(PhoneIntents.Owner("research") + PhoneIntents.Unattended) {
            runCatching { chat().complete(conversation(), JSONArray(), "auto").content }.exceptionOrNull()?.message }
        assertEquals("budget reached", quiet)
        assertTrue(world.chats.isEmpty())
        assertTrue(say().endsWith("ok"))
    }

    /** His words of 31 December 2026: told first, then the free service by itself; if none can, he is told. */
    @Test fun heIsToldBeforeAFreeServiceIsAskedAndWhenNothingGoesOn() = runBlocking {
        ready("one")
        paid = ::budget
        val chat = chat()
        repeat(2) { assertTrue(say(chat).endsWith("ok")) }
        assertEquals("before the free one was asked, once for one piece of work", listOf("moving after 0"), said)
        said.clear()
        world.chat = { MockResponse().setResponseCode(503) }
        assertEquals("budget reached", say())
        assertEquals(listOf("moving after 2", "stopped, free asked: true"), said)
        said.clear()
        policy.choose(ProviderMode.PAID_ONLY)
        assertEquals("he chose the paid one alone", "budget reached", say())
        assertEquals(listOf("stopped, free asked: false"), said)
    }

    @Test fun anEmptyBalanceOrAMissingKeyGoesToAFreeServiceAtOnce() = runBlocking {
        ready("one")
        for (failure in listOf(IOException("DeepSeek HTTP 402"), DeepSeekKeyMissing())) {
            paid = { throw failure }
            assertTrue(say().endsWith("ok"))
            PrimaryRest.shared.over()
        }
        paid = { throw IOException("DeepSeek HTTP 400") }
        assertEquals("a request Eagle made wrong stays an error", "DeepSeek HTTP 400", say())
    }

    @Test fun afterAnOutageTheNextMessagesDoNotWaitForItAgain() = runBlocking {
        ready("one")
        paid = { throw IOException("DeepSeek HTTP 503") }
        val first = chat()
        repeat(2) { assertEquals("a short failure is waited for", "DeepSeek HTTP 503", say(first)) }
        assertTrue(say(first).endsWith("ok"))
        assertEquals(3, paidCalls)
        repeat(3) { assertTrue(say().endsWith("ok")) }
        assertEquals("it rests", 3, paidCalls)
        world.chat = { MockResponse().setResponseCode(503) }
        paid = { ModelTurn("paid") }
        assertEquals("no free one left: it is asked again and answers", "paid", say())
        world.chat = { null }
        assertEquals("and leads again", "paid", say())
    }

    @Test fun aFreeServiceThatTookOverFinishesTheTaskWithoutRepeatingAChange() = runBlocking {
        ready("one")
        val task = chat()
        assertEquals("paid", say(task, tools = tools))
        paid = ::budget
        world.chat = { world.says("ok") }
        assertTrue(say(task, changed, tools).endsWith("ok"))
        assertFalse("the tool for changes is not offered again", "\"tools\"" in world.chats.last().body)
        val asked = paidCalls
        paid = { ModelTurn("paid") }
        assertTrue("no way back in the middle", say(task, changed, tools).endsWith("ok"))
        assertEquals(asked, paidCalls)
    }

    @Test fun aRefusalOfAFreeServiceIsNotCarriedToAnother() = runBlocking {
        ready("one"); ready("two")
        paid = { throw IOException("DeepSeek HTTP 402") }
        world.chat = { MockResponse().setResponseCode(403) }
        say()
        assertEquals(1, world.chats.size)
        assertEquals(0, gemini)
    }

    /** Dot's cases of 25 December 2026. */
    @Test fun nobodyButAFreeServiceFollowsThePaidPrimary() = runBlocking {
        var second = 0
        backup = BackupRoute("second paid", true, object : LLMProvider {
            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
                second++
                return ModelTurn("charged")
            } })
        for (failure in listOf("DeepSeek HTTP 402", "a reply that was lost")) {
            paid = { throw IOException(failure) }
            val message = chat()
            repeat(3) { assertEquals(failure, say(message)) }
        }
        ready("one")
        paid = { throw IOException("DeepSeek HTTP 402") }
        world.chat = { policy.choose(ProviderMode.PAID_ONLY); world.says("too late") }
        assertFalse("he changed his choice meanwhile", say().endsWith("too late"))
        assertEquals("nothing followed", listOf(0, 0), listOf(second, gemini))
    }

    @Test fun paidOnlyAsksNobodyElse() = runBlocking {
        ready("one")
        policy.choose(ProviderMode.PAID_ONLY)
        assertEquals("paid", say())
        paid = ::budget
        assertEquals("budget reached", say())
        assertTrue(world.chats.isEmpty())
    }

    @Test fun freeOnlyNeverAsksThePaidPrimary() = runBlocking {
        ready("one"); ready("costly", price = "1")
        policy.allowPaid(false)
        policy.choose(ProviderMode.FREE_ONLY)
        assertTrue(say().endsWith("ok"))
        world.chat = { MockResponse().setResponseCode(503) }
        PrimaryRest.shared.over()
        assertTrue("an honest failure", "paid" != say())
        assertEquals(0, paidCalls)
        assertEquals(setOf("key-one"), world.chats.map { it.key }.toSet())
        assertEquals(0, gemini)
    }

    @Test fun inFreeOnlyNothingLeavesForThePaidModelFromAnyPartOfEagle() = runBlocking {
        GroqKeyStore(world.phone, "deepseek").save("dummy-deep")
        policy.choose(ProviderMode.FREE_ONLY)
        for (provider in listOf(ModelProviderFactory.primary(world.phone), ModelProviderFactory.create(world.phone)))
            assertTrue(refusedHere(runCatching { provider.complete(talk(), JSONArray(), "auto") }.exceptionOrNull()))
        assertEquals("nothing was spent", 0L, SpendMeter.Store(world.phone).status(SpendMeter.DEEPSEEK).month)
    }

    /** Texts do not exist outside Android: asking for the one of this refusal is the refusal. The emulator shows it. */
    private fun refusedHere(e: Throwable?): Boolean = e is ProviderFailure.Unavailable ||
        generateSequence(e) { it.cause }.any { "getString" in it.message.orEmpty() }

    @Test fun aChangeOfTheChoiceEndsTheFreeWorkOfTheOldOne() = runBlocking {
        ready("one")
        paid = ::budget
        val task = chat()
        assertTrue(say(task).endsWith("ok"))
        policy.choose(ProviderMode.PAID_ONLY)
        val before = world.chats.size
        say(task)
        assertEquals(before, world.chats.size)
        assertEquals("budget reached", say())
        assertEquals(before, world.chats.size)
    }

    @Test fun theRestOfThePaidPrimaryIsShortAndEndsWithAnAnswer() {
        var now = 0L
        val rest = PrimaryRest { now }
        assertFalse(rest.active)
        rest.begin(); assertTrue(rest.active)
        now = PrimaryRest.MILLIS; assertFalse(rest.active)
        rest.begin(); rest.over(); assertFalse(rest.active)
    }

    /** The last check, as a request leaves: his choice may have changed since the message began. */
    @Test fun thePaidModelIsCheckedAgainAsEachRequestLeaves() {
        var left = 0
        val client = okhttp3.OkHttpClient.Builder().addInterceptor(ProviderMode.paidGuard(world.phone))
            .addInterceptor { left++; throw IOException("synthetic: the wire") }.build()
        val request = okhttp3.Request.Builder().url("https://paid.example/v1").build()
        fun send() = runCatching { client.newCall(request).execute().close() }
        for (mode in listOf(ProviderMode.AUTO, ProviderMode.PAID_ONLY)) {
            policy.choose(mode)
            assertEquals("synthetic: the wire", send().exceptionOrNull()?.message)
        }
        policy.choose(ProviderMode.FREE_ONLY)
        assertTrue(send().isFailure)
        assertEquals(2, left)
    }

    /** A review of an answer goes to whoever gave it, not quietly to the paid primary. */
    @Test fun theServiceThatTookOverAlsoReviewsItsAnswer() = runBlocking {
        ready("one")
        paid = ::budget
        val message = chat()
        assertTrue(say(message).endsWith("ok"))
        val asked = paidCalls
        assertEquals("ok", message.primary.complete(talk(), JSONArray(), "none").content)
        assertEquals(asked, paidCalls)
        assertEquals(2, world.chats.size)
    }
}
