package org.ecangi.agent.iaaa.provider

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import org.ecangi.agent.GroqKeyStore
import org.ecangi.agent.iaaa.GeminiFallbackProvider
import org.ecangi.agent.iaaa.ModelProviderFactory
import org.ecangi.agent.iaaa.ProviderFailure
import org.ecangi.agent.iaaa.deepmemory.BackupExtras
import org.ecangi.agent.iaaa.deepmemory.DynamicProviderBackup
import org.ecangi.agent.iaaa.provider.ProviderWorld.Companion.model
import org.ecangi.agent.iaaa.provider.ProviderWorld.Companion.talk
import org.ecangi.agent.iaaa.spend.SpendMeter
import org.json.JSONArray
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** The known free services, his paid primary behind them, and his one backup model, over real requests. */
class FreeSlotFlowTest {
    @get:Rule val folder = TemporaryFolder()
    private lateinit var world: ProviderWorld
    private val phone get() = world.phone
    private val policy get() = FreeProviderPolicy(phone)

    @Before fun start() { world = ProviderWorld(folder.root) }
    @After fun stop() = world.close()

    private fun draft() = checkNotNull(FreeProviderProfile.draft(FreeProviderSlot.OPEN_ROUTER, "", "maker/m:free",
        "key-slot", confirmedFreePlan = true))

    private suspend fun saveSlot() = FreeProviderProfiles(phone).save(
        checkNotNull(FreeProviderRuntime.examine(phone, draft()).profile).withPrivateConsent(true))

    @Test fun onlyAProvenZeroPriceServiceIsTestedAndUsed() = runBlocking {
        val groq = checkNotNull(FreeProviderProfile.draft(FreeProviderSlot.GROQ, "", "m", "key-g", true))
        assertEquals(ModelExam.Result.REFUSED, FreeProviderRuntime.examine(phone, groq).result)
        assertTrue(world.seen.isEmpty())
        world.french = false
        assertEquals(ModelExam.Result.WRONG_ANSWER, FreeProviderRuntime.examine(phone, draft()).result)
        world.french = true
        saveSlot()
        policy.enable(true)
        val route = FreeProviderRuntime.route(phone)
        assertEquals("ok", route.attempt(talk(), JSONArray(), "auto")?.content)
        assertEquals("OpenRouter / maker/m:free", route.selectedName)
        FreeProviderProfiles(phone).remove(FreeProviderSlot.OPEN_ROUTER)
        assertTrue(runCatching { route.attempt(talk(), JSONArray(), "auto") }.isFailure)
    }

    @Test fun hisPaidPrimaryAnswersOnlyWithConsentAndOnlyOnceFreeIsUsedUp() = runBlocking {
        GroqKeyStore(phone, "deepseek").save("key-deep")
        saveSlot()
        policy.enable(true)
        world.keyInfo = world.keyInfo.replace("\"remaining\":50", "\"remaining\":0")
        world.chat = { if (it.key == "key-slot") MockResponse().setResponseCode(429) else null }
        suspend fun use() = FreeProviderRuntime.route(phone).attempt(talk(), JSONArray(), "auto")
        assertTrue("no consent, no payment", runCatching { use() }.isFailure)
        policy.allowPaid(true)
        assertNull("the paid primary may answer", use())
        val identity = policy.paidIdentity()
        assertTrue(identity.startsWith("deepseek:") && "key-deep" !in identity)
        GroqKeyStore(phone, "deepseek").save("key-other")
        assertNotEquals(identity, policy.paidIdentity())
        assertFalse("consent does not move to another key", policy.paidAllowed)
    }

    @Test fun theChatFactoryPutsTheFreeServiceFirstAndSaysWhoAnswered() = runBlocking {
        saveSlot()
        policy.enable(true)
        val chat = ModelProviderFactory.create(phone, freeFirstChat = true) as GeminiFallbackProvider
        val answer = chat.complete(talk(), JSONArray(), "auto").content.orEmpty()
        assertTrue(answer, "OpenRouter / maker/m:free" in answer && answer.endsWith("ok"))
        val other = ModelProviderFactory.create(phone) as GeminiFallbackProvider
        assertNull("other work keeps its own approval", other.freeFirst)
    }

    @Test fun hisOwnMainModelIsBoundToItsKeyAndMetered() = runBlocking {
        val store = BackupModel.Store(phone)
        val model = model("Main", "https://main.example/v1", "m", "1")
        assertTrue(store.save(model, "key-main"))
        assertNull("not tested yet", BackupMind.of(phone))
        store.update { it.examined(ModelExam.Result.PASSED, "key-main", false).copy(shareAll = true, first = true) }
        val mind = checkNotNull(BackupMind.main(phone))
        assertEquals(mind.id, ModelProviderFactory.primaryId(phone))
        policy.allowPaid(true)
        assertTrue(policy.paidAllowed)
        val provider = ModelProviderFactory.primary(phone)
        assertTrue("no budget, no paid request",
            runCatching { provider.complete(talk(), JSONArray(), "none") }.isFailure)
        SpendMeter.Store(phone).setBudget(SpendMeter.BACKUP, 5.0)
        assertEquals("ok", provider.complete(talk(), JSONArray(), "none").content)
        assertTrue("without token counts its cost is unknown",
            SpendMeter.Store(phone).status(SpendMeter.BACKUP).unknownMonth)
        store.update { it.copy(prices = BackupModel.Prices(2.0, 2.0)) }
        assertTrue(runCatching { provider.complete(talk(), JSONArray(), "none") }.exceptionOrNull()
            is ProviderFailure.Unavailable)
        assertFalse(policy.paidAllowed)
        store.remove()
        assertEquals("deepseek", ModelProviderFactory.primaryId(phone))
    }

    @Test fun aBackupCarriesTheOlderSettingsWithoutAnyKey() = runBlocking {
        saveSlot()
        assertTrue(BackupModel.Store(phone).save(model("Old", "https://old.example/v1", "m"), "key-old"))
        val rows = DynamicProviderBackup.legacy(phone)
        assertEquals(2, rows.length())
        assertFalse("key-" in rows.toString())
        val whole = BackupExtras.export(BackupExtras.Stores.forApp(phone))
        assertEquals(2, whole.getJSONArray(DynamicProviderBackup.FIELD).length())
        world.storageOpens = false
        assertTrue(BackupExtras.export(BackupExtras.Stores.forApp(phone)).getBoolean("provider_settings_unreadable"))
    }

    @Test fun keysMoveFromTheOldPlaceOnceAndSealedStorageThatIsShutKeepsNothingInTheOpen() {
        val old = phone.getSharedPreferences("ignacio_basic_prefs", 0)
        old.edit().putString("groq_key", "key-legacy").commit()
        val store = GroqKeyStore(phone, "groq")
        assertEquals("key-legacy", store.read())
        assertFalse(old.contains("groq_key"))
        store.clear()
        assertEquals("", store.read())
        assertTrue(runCatching { store.save("k".repeat(513)) }.isFailure)
        world.storageOpens = false
        assertEquals("", GroqKeyStore(phone, "groq").read())
        assertTrue(runCatching { GroqKeyStore(phone, "groq").save("key-new") }.isFailure)
        assertTrue(runCatching { GroqKeyStore(phone, "dynamic_provider_registry").read() }.isFailure)
        assertTrue(runCatching { GroqKeyStore(phone, "backup_model", preserveOnFailure = true).read() }.isFailure)
        assertFalse(old.contains("groq_key"))
        assertTrue(runCatching { GroqKeyStore(phone, "unknown") }.isFailure)
    }
}
