package org.ecangi.agent.iaaa.provider

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import org.ecangi.agent.iaaa.ProviderFailure
import org.ecangi.agent.iaaa.provider.ProviderWorld.Companion.model
import org.ecangi.agent.iaaa.provider.ProviderWorld.Companion.talk
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.ecangi.agent.iaaa.spend.SpendMeter
import org.json.JSONArray
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** A provider he added himself, from its test to his conversation, over real requests. */
class DynamicProviderFlowTest {
    @get:Rule val folder = TemporaryFolder()
    private lateinit var world: ProviderWorld
    private val registry get() = DynamicProviderRegistry(world.phone)
    private val policy get() = FreeProviderPolicy(world.phone)

    @Before fun start() { world = ProviderWorld(folder.root) }
    @After fun stop() = world.close()

    private suspend fun ready(name: String, key: String = "key-$name", price: String = "0",
                              url: String = ProviderWorld.ROUTER): DynamicProviderRegistry.Profile {
        val added = registry.add(model(name, url, price = price), key, paid = price != "0")
        assertEquals(ModelExam.Result.PASSED, DynamicProviderRuntime.examine(world.phone, added))
        return checkNotNull(registry.qualify(added, ModelExam.Result.PASSED, share = true))
    }

    /** Two free providers, of which "one" is asked first. */
    private suspend fun fasterThanTwo(): DynamicProviderRegistry.Profile {
        val one = ready("one")
        val two = ready("two")
        registry.observe(one) { it.copy(estimateMillis = 1) }
        registry.observe(two) { it.copy(estimateMillis = 100_000) }
        policy.enable(true)
        return one
    }
    private fun asked(key: String) = world.chats.count { it.key == key && "hello" in it.body }

    private suspend fun ask(text: String = "hello") =
        FreeProviderRuntime.route(world.phone).attempt(talk(text), JSONArray(), "auto")?.content

    @Test fun aTestedFreeProviderAnswersHisConversationAndIsRemembered() = runBlocking {
        val one = ready("one")
        assertNull("not before he turns it on", ask())
        policy.enable(true)
        assertEquals("ok", ask("only this"))
        val sent = world.chats.last()
        assertEquals("openrouter.ai" to "key-one", sent.host to sent.key)
        assertTrue("only this" in sent.body)
        assertTrue(checkNotNull(registry.get(one.id)).health.estimateMillis > 0)
        val spent = SpendMeter.Store(world.phone).status(DynamicProviderRuntime.account(one))
        assertEquals(0L to false, spent.month to spent.unknownMonth)
    }

    @Test fun whenOneServiceIsDownTheNextFreeOneAnswersAndTheFirstRests() = runBlocking {
        val one = fasterThanTwo()
        world.chat = { if (it.key == "key-one") MockResponse().setResponseCode(503) else null }
        repeat(3) { assertEquals("ok", ask()) }
        assertEquals(1, registry.get(one.id)?.health?.failures)
        assertEquals("asked once, then it rests", 1, asked("key-one"))
        assertEquals(3, asked("key-two"))
    }

    @Test fun aSpentDailyQuotaIsReadFromTheAccountAndHeld() = runBlocking {
        val one = fasterThanTwo()
        world.keyInfo = world.keyInfo.replace("\"remaining\":50", "\"remaining\":0")
        world.chat = { if (it.key == "key-one") MockResponse().setResponseCode(429) else null }
        repeat(3) { assertEquals("ok", ask()) }
        val health = checkNotNull(registry.get(one.id)).health
        assertTrue(health.dailyQuotaBlocked)
        assertEquals(0, health.quotaRemaining)
        assertEquals(1, asked("key-one"))
    }

    @Test fun aReportedChargeEndsTheFreeUseOfThatAccount() = runBlocking {
        ready("one")
        policy.enable(true)
        world.chat = { world.says("paid?", cost = 0.01) }
        assertTrue(runCatching { ask() }.exceptionOrNull() is ProviderFailure.Unavailable)
        world.chat = { null }
        val before = world.chats.size
        assertTrue(runCatching { ask() }.isFailure)
        assertEquals("nothing more is sent", before, world.chats.size)
    }

    @Test fun aPaidProviderIsMeteredAndWorksOnlyInsideHisBudget() = runBlocking {
        val store = SpendMeter.Store(world.phone)
        store.setBudget(SpendMeter.BACKUP, 5.0)
        val paid = ready("paid", price = "1", url = "https://paid.example/v1")
        policy.enable(true)
        world.chat = { world.says("answer", cost = 0.002) }
        store.setBudget(SpendMeter.BACKUP, null)
        val tested = world.chats.size
        val before = store.status(SpendMeter.BACKUP).month
        assertTrue("no budget", runCatching { ask() }.isFailure)
        assertEquals(tested, world.chats.size)
        store.setBudget(SpendMeter.BACKUP, 5.0)
        assertEquals("answer", ask())
        assertEquals(2000L, store.status(DynamicProviderRuntime.account(paid)).month - before)
        assertEquals("in his shared budget too", 2000L, store.status(SpendMeter.BACKUP).month - before)
        store.setBudget(SpendMeter.BACKUP, 0.002)
        val sent = world.chats.size
        assertTrue(runCatching { ask() }.isFailure)
        assertEquals(sent, world.chats.size)
    }

    @Test fun stopAndEveryChangeEndTheRoute() = runBlocking {
        val one = ready("one")
        policy.enable(true)
        val route = FreeProviderRuntime.route(world.phone)
        world.chat = { registry.setEnabled(one.id, false); null }
        assertTrue(runCatching { route.attempt(talk(), JSONArray(), "auto") }.exceptionOrNull()
            is ProviderFailure.Unavailable)
        world.chat = { null }
        val two = ready("two")
        world.chat = { ScreenPolicy.stopAll(byOwner = true); null }
        assertTrue(runCatching { ask() }.exceptionOrNull() is CancellationException)
        ScreenPolicy.resume(byOwner = true)
        world.chat = { policy.enable(false); null }
        assertTrue(runCatching { ask() }.isFailure)
        assertTrue(registry.current(two) && !registry.current(one))
    }

    @Test fun theTestNeedsAnApprovedPriceTheRightAnswerAndFrench() = runBlocking {
        val unknown = registry.add(model("x", "https://x.example/v1"), "key-x", paid = false)
        assertTrue(runCatching { DynamicProviderRuntime.examine(world.phone, unknown) }.exceptionOrNull()
            is ProviderFailure.Unavailable)
        assertTrue(world.seen.isEmpty())
        val free = registry.add(model("free"), "key-free", paid = false)
        world.french = false
        assertEquals(ModelExam.Result.WRONG_ANSWER, DynamicProviderRuntime.examine(world.phone, free))
        world.chat = { MockResponse().setResponseCode(401) }
        assertEquals(ModelExam.Result.BAD_KEY, DynamicProviderRuntime.examine(world.phone, free))
        assertEquals("a refused key rests until he edits it", Long.MAX_VALUE,
            registry.get(free.id)?.health?.blockedUntilMillis)
    }

    @Test fun aCatalogModelIsFreeOnlyWithItsProofFromTheAccountItself() = runBlocking {
        val added = registry.add(model("plain", id = "maker/plain"), "key-p", paid = false)
        assertNull("not listed at zero",
            runCatching { DynamicProviderRuntime.verifyFree(world.phone, added) }.getOrThrow())
        world.catalog = """{"data":[{"id":"maker/plain",
            "pricing":{"prompt":"0","completion":"0","request":"0","image":"0"}}]}"""
        val proven = checkNotNull(DynamicProviderRuntime.verifyFree(world.phone, added))
        assertEquals(DynamicProviderRegistry.Billing.FREE, proven.billing)
        assertNull("already proven", DynamicProviderRuntime.verifyFree(world.phone, proven))
        assertEquals(ModelExam.Result.PASSED, DynamicProviderRuntime.examine(world.phone, proven))
        registry.remove(proven.id)
        val again = registry.add(model("plain", id = "maker/plain"), "key-p", paid = false)
        world.keyInfo = world.keyInfo.replace("\"limit\":0", "\"limit\":5")
        assertNull("an account that may spend", DynamicProviderRuntime.verifyFree(world.phone, again))
        assertFalse(checkNotNull(registry.get(again.id)).eligible)
    }

    @Test fun aModelTooSmallForTheRequestIsNotAsked() = runBlocking {
        val small = registry.add(model("small").copy(contextLimit = 1024), "key-s", paid = false)
        checkNotNull(registry.qualify(small, ModelExam.Result.PASSED, share = true))
        ready("large")
        policy.enable(true)
        assertEquals("ok", ask("x".repeat(3000)))
        assertTrue(world.chats.none { it.key == "key-s" })
    }
}
