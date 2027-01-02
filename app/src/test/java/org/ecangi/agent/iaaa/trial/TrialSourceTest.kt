package org.ecangi.agent.iaaa.trial

import kotlinx.coroutines.runBlocking
import org.ecangi.agent.GroqKeyStore
import org.ecangi.agent.iaaa.ask
import org.ecangi.agent.iaaa.provider.DynamicProviderRegistry
import org.ecangi.agent.iaaa.provider.FreeProviderPolicy
import org.ecangi.agent.iaaa.provider.FreeProviderProfile
import org.ecangi.agent.iaaa.provider.FreeProviderProfiles
import org.ecangi.agent.iaaa.provider.FreeProviderRuntime
import org.ecangi.agent.iaaa.provider.FreeProviderSlot
import org.ecangi.agent.iaaa.provider.ProviderMode
import org.ecangi.agent.iaaa.provider.ProviderWorld
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** His real settings, keys and meter, with the services answering on this machine. */
class TrialSourceTest {
    @get:Rule val folder = TemporaryFolder()
    private lateinit var world: ProviderWorld
    private val phone get() = world.phone
    private val source get() = PhoneTrialSource(phone)

    @Before fun start() { world = ProviderWorld(folder.root)
        world.catalog = """{"data":[{"id":"maker/new:free","supported_parameters":["tools"],"pricing":{"prompt":"0","completion":"0"}},
            {"id":"maker/paid","supported_parameters":["tools"],"pricing":{"prompt":"0.001","completion":"0.001"}}]}"""
    }
    @After fun stop() = world.close()

    private suspend fun key() = FreeProviderProfiles(phone).save(checkNotNull(FreeProviderRuntime.examine(phone,
        checkNotNull(FreeProviderProfile.draft(FreeProviderSlot.OPEN_ROUTER, "", "maker/old:free", "key-slot", true)))
            .profile))

    @Test fun withoutAnyKeyThereIsNothingToTryAndNothingIsSent() = runBlocking {
        assertEquals(emptyList<String>(), source.candidates()!!.map { it.id })
        assertEquals(emptyList<String>(), source.paidNames())
        assertTrue(world.seen.isEmpty())
    }

    @Test fun onlyAFreeModelOfHisKeyIsOfferedAndATrialDoesNotChangeHisSettings() = runBlocking {
        key()
        val found = source.candidates()!!
        assertEquals(listOf("maker/new:free"), found.map { it.id })
        found.single().mind().ask(ProviderWorld.talk())
        assertEquals("maker/old:free", FreeProviderProfiles(phone).read(FreeProviderSlot.OPEN_ROUTER)!!.model.model)
    }

    @Test fun afterHisYesItTakesThePlaceAndThePaidOneStaysBehindIt() = runBlocking {
        key(); GroqKeyStore(phone, "deepseek").save("key-deep")
        assertEquals("the service does not say what it keeps", 1, source.candidates()!!.size)
        assertNull(source.candidates()!!.single().adopt(true))
        val kept = FreeProviderProfiles(phone).read(FreeProviderSlot.OPEN_ROUTER)!!
        assertEquals("maker/new:free", kept.model.model); assertTrue(kept.eligibleForPrivateContext)
        assertEquals(ProviderMode.FREE_FIRST, FreeProviderPolicy(phone).mode)
        assertTrue(FreeProviderPolicy(phone).paidAllowed)
    }

    @Test fun aModelThatFailsItsCheckChangesNothing() = runBlocking {
        key(); world.french = false
        assertNotNull(source.candidates()!!.single().adopt(true))
        assertEquals("maker/old:free", FreeProviderProfiles(phone).read(FreeProviderSlot.OPEN_ROUTER)!!.model.model)
        assertEquals(ProviderMode.AUTO, FreeProviderPolicy(phone).mode)
    }

    @Test fun aServiceHeAddedCanBeTriedToo() = runBlocking {
        DynamicProviderRegistry(phone).add(ProviderWorld.model("Mine", "https://api.mine.example/v1", "big", "1"),
            "key-mine", true)
        assertEquals("Mine / big" to false, source.candidates()!!.single().let { it.id to it.free })
    }

    @Test fun whatWasSeenIsRemembered() {
        source.see(setOf("a")); source.see(setOf("b"))
        assertEquals(setOf("a", "b"), source.seen())
    }
}
