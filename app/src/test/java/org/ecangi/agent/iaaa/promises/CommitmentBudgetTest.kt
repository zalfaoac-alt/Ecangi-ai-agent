package org.ecangi.agent.iaaa.promises

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelProviderFactory
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.modules.ModuleAuditLog
import org.ecangi.agent.iaaa.modules.ModuleRegistry
import org.ecangi.agent.iaaa.provider.DynamicProviderRegistry
import org.ecangi.agent.iaaa.provider.ModelExam
import org.ecangi.agent.iaaa.provider.ProviderWorld
import org.ecangi.agent.iaaa.provider.ServiceTold
import org.ecangi.agent.iaaa.spend.SpendMeter
import org.json.JSONArray
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

/** The commitments engine without a budget: mail and files wait; his chats may go on with a free service. */
class CommitmentBudgetTest {
    @get:Rule val folder = TemporaryFolder()
    private lateinit var world: ProviderWorld
    private var paidCalls = 0
    private val said = mutableListOf<String>()
    private val told = object : ServiceTold {
        override fun moving(cause: Throwable): Boolean { said += "moving"; return true }
        override fun stopped(cause: Throwable, freeAsked: Boolean): Throwable = cause.also { said += "stopped" }
        override fun answered(name: String) = Unit
        override fun why(cause: Throwable, language: String) = ""
    }

    @Before fun start() {
        world = ProviderWorld(folder.root)
        ModelProviderFactory.modelOverride = { object : LLMProvider {
            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
                paidCalls++
                if (SpendMeter.Store(world.phone).status(SpendMeter.DEEPSEEK).closed)
                    throw SpendMeter.BudgetReached(SpendMeter.DEEPSEEK, "no budget")
                return ModelTurn("paid")
            }
        } }
    }
    @After fun stop() { ModelProviderFactory.modelOverride = null; world.close() }

    private val ports get() = CommitmentAndroidPorts(world.phone, ModuleRegistry(File(folder.root, "modules.json"),
        ModuleAuditLog(File(folder.root, "audit.jsonl"))), told)
    private fun ask(source: CommitmentSource) = runBlocking {
        try { ports.model("x", ownWords = source == CommitmentSource.CHATS) } catch (_: IOException) { "waits" } }

    @Test fun insideHisBudgetEverySourceIsReadByThePaidService() {
        SpendMeter.Store(world.phone).setBudget(SpendMeter.DEEPSEEK, 5.0)
        assertEquals(listOf("paid", "paid"), listOf(CommitmentSource.CHATS, CommitmentSource.GMAIL).map(::ask))
    }

    @Test fun withoutABudgetMailNeverMovesAndNothingPaidIsAsked() {
        assertEquals("nothing free is set up", "waits", ask(CommitmentSource.CHATS))
        assertEquals(listOf("stopped"), said)
        val registry = DynamicProviderRegistry(world.phone)
        runBlocking { registry.qualify(registry.add(ProviderWorld.model("one"), "key-one", paid = false),
            ModelExam.Result.PASSED, share = true) }
        assertEquals("waits", ask(CommitmentSource.GMAIL))
        assertEquals("waits", ask(CommitmentSource.FILES))
        assertEquals(0, paidCalls)
        assertTrue(world.chats.isEmpty())
        said.clear()
        assertTrue("his chats go on free", ask(CommitmentSource.CHATS).endsWith("ok"))
        assertEquals("he is told first", listOf("moving"), said)
    }

    @Test fun onlyAQuestionInHisOwnWordsMovesAlsoWhenTheBudgetIsTooSmallForIt() = runBlocking {
        val meter = SpendMeter.Store(world.phone).also { it.setBudget(SpendMeter.DEEPSEEK, 5.0) }
        val registry = DynamicProviderRegistry(world.phone)
        registry.qualify(registry.add(ProviderWorld.model("one"), "key-one", paid = false), ModelExam.Result.PASSED,
            share = true)
        var small = true
        ModelProviderFactory.modelOverride = { object : LLMProvider {
            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String) =
                if (small) throw SpendMeter.BudgetReached(SpendMeter.DEEPSEEK, "too small") else ModelTurn("paid")
        } }
        val phone = ports
        assertFalse("inside his budget", phone.ownWordsOnly)
        try { phone.model("a mail sentence", ownWords = false); fail("it must wait") } catch (_: IOException) { }
        assertTrue("nothing left for a question", phone.ownWordsOnly)
        assertTrue(world.chats.isEmpty())
        assertTrue(phone.model("his own words", ownWords = true).endsWith("ok"))
        small = false
        meter.setBudget(SpendMeter.DEEPSEEK, 9.0)
        assertFalse("he raised it", phone.ownWordsOnly)
        assertEquals("paid", phone.model("a mail sentence", ownWords = false))
    }
}
