package org.ecangi.agent.cleanv2.components

import androidx.compose.runtime.mutableStateOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import org.ecangi.agent.R
import org.ecangi.agent.iaaa.provider.BackupModel
import org.ecangi.agent.iaaa.provider.DynamicProviderRegistry
import org.ecangi.agent.iaaa.provider.FreeProviderProfiles
import org.ecangi.agent.iaaa.provider.FreeProviderSlot
import org.ecangi.agent.iaaa.provider.ProviderWorld
import org.ecangi.agent.iaaa.provider.get
import org.ecangi.agent.iaaa.provider.list
import org.ecangi.agent.iaaa.spend.SpendMeter
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** What the buttons of the provider screens do, without the screen. */
class ProviderEditorActionsTest {
    @get:Rule val folder = TemporaryFolder()
    private lateinit var world: ProviderWorld

    @Before fun start() { world = ProviderWorld(folder.root) }
    @After fun stop() = world.close()

    /** Presses a button and waits until its work is done. */
    private fun press(button: (CoroutineScope) -> Unit) = runBlocking {
        val work = Job()
        button(CoroutineScope(coroutineContext + work))
        work.children.forEach { it.join() }
    }

    private val listed = """{"data":[{"id":"maker/m:free","context_length":64000,
        "pricing":{"prompt":"0","completion":"0"}},{"id":"maker/costly",
        "pricing":{"prompt":"0.1","completion":"0"}}]}"""

    @Test fun aProviderIsFoundSavedTestedAndSharedOnlyAsHeChose() {
        val registry = DynamicProviderRegistry(world.phone)
        val saved = mutableStateOf<DynamicProviderRegistry.Profile?>(null)
        val draft = DynamicEditorDraft(null)
        var changes = 0
        fun actions(scope: CoroutineScope) =
            DynamicEditorActions(registry, saved, draft, world.phone, scope) { changes++ }
        draft.url = ProviderWorld.ROUTER; draft.key = "key-one"; draft.boundAt = draft.url
        world.catalog = listed
        press { actions(it).discover() }
        assertEquals(listOf("maker/m:free", "maker/costly"), draft.models.map { it.id })
        assertTrue(draft.selecting && !draft.busy)
        world.catalog = "<html>"
        press { actions(it).discover() }
        assertEquals(R.string.independence_catalog_failed, draft.status)
        assertNull("no name, no model", draft.saveDraft(registry, null))
        draft.name = "Mine"; draft.model = "maker/m:free"; draft.limit = "12"
        assertNull("a limit that cannot be meant", draft.saveDraft(registry, null))
        draft.limit = "64000"
        val profile = checkNotNull(draft.saveDraft(registry, null))
        press { actions(it).update(profile) }
        assertEquals("", draft.key)
        draft.share = true
        press { actions(it).qualify(profile) }
        assertEquals(R.string.independence_passed, draft.status)
        assertTrue(registry.list().single().eligible)
        val tested = checkNotNull(saved.value)
        world.french = false
        press { actions(it).qualify(tested) }
        assertEquals(R.string.independence_wrong_answer, draft.status)
        press { actions(it).qualify(profile) }
        assertEquals("an older version is not tested", R.string.free_first_exam_failed, draft.status)
        val edited = checkNotNull(draft.apply { name = "Renamed" }.saveDraft(registry, tested))
        assertFalse("every edit asks for the test again", checkNotNull(registry.get(edited.id)).eligible)
        assertTrue(changes > 0)
    }

    @Test fun aFreeSlotIsSavedOnlyAfterItsTest() {
        val slot = FreeProviderSlot.OPEN_ROUTER
        val profiles = FreeProviderProfiles(world.phone)
        val draft = FreeProfileDialog(slot, null)
        fun press(action: FreeDialogActions.() -> Unit) = press { scope: CoroutineScope ->
            FreeDialogActions(slot, profiles, world.phone, scope, draft).action() }
        press { discover() }
        assertEquals("no key yet", R.string.independence_invalid, draft.status)
        draft.key = "key-slot"
        world.catalog = listed
        press { discover() }
        assertEquals("only the free one is offered", listOf("maker/m:free"), draft.options.map { it.id })
        draft.model = "maker/m:free"
        press { qualify() }
        assertEquals("he has not confirmed the free plan", R.string.independence_invalid, draft.status)
        draft.confirmedFree = true
        world.chat = { MockResponse().setResponseCode(500) }
        press { qualify() }
        assertEquals("the real reason is shown", R.string.independence_unreachable, draft.status)
        assertNull(profiles.read(slot))
        world.chat = { MockResponse().setResponseCode(404) }
        press { findWorking() }
        assertEquals(R.string.free_first_none_passed, draft.status)
        assertNull(profiles.read(slot))
        world.chat = { null }
        draft.privateConsent = true
        press { qualify() }
        assertEquals(R.string.independence_passed, draft.status)
        assertTrue(checkNotNull(profiles.read(slot)).eligibleForPrivateContext)
        assertEquals("", draft.key)
        draft.question = "What is the capital of Lebanon?"
        press { probe() }
        assertEquals("ok", draft.reply)
        profiles.remove(slot); draft.saved = null; draft.key = "key-slot"; draft.model = ""
        press { findWorking() }
        assertEquals("one tap finds and saves it", R.string.independence_passed to "maker/m:free",
            draft.status to profiles.read(slot)?.model?.model)
        assertEquals("maker/m:free", draft.model)
        world.catalog = "<html>"
        press { discover() }
        assertEquals(R.string.independence_catalog_failed, draft.status)
    }

    @Test fun theBackupModelIsSavedThenTestedAndAFailureIsNamed() {
        val store = BackupModel.Store(world.phone)
        val draft = BackupProviderDraft(null, null)
        fun press(action: BackupActions.() -> Unit) = press { scope: CoroutineScope ->
            BackupActions(store, draft, world.phone, scope).action() }
        draft.name = "One"; draft.url = "https://one.example/v1"; draft.model = "m"
        draft.input = "1"; draft.output = "1"
        press { save() }
        assertEquals("no key", R.string.independence_invalid, draft.status)
        draft.key = "key-one"; draft.draftAddress = draft.url
        world.catalog = listed
        press { discover() }
        assertEquals(R.string.independence_catalog_ready, draft.catalogStatus)
        world.catalog = "<html>"
        press { discover() }
        assertEquals(R.string.independence_catalog_failed, draft.catalogStatus)
        draft.contextLimit = "7"
        press { save() }
        assertEquals(R.string.independence_invalid, draft.status)
        draft.contextLimit = ""
        // A paid model is tested only inside his budget for it.
        SpendMeter.Store(world.phone).setBudget(SpendMeter.BACKUP, 5.0)
        world.chat = { MockResponse().setResponseCode(401) }
        press { save() }
        assertEquals(R.string.independence_bad_key, draft.status)
        assertEquals("One", draft.saved?.name)
        assertFalse(checkNotNull(draft.saved).accepted(store.key()))
        press { change { it.copy(name = "Two") } }
        assertEquals("Two", store.read()?.name)
    }
}
