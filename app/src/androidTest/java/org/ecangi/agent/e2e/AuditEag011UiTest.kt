package org.ecangi.agent.e2e

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.ecangi.agent.cleanv2.components.DeepMemoryScreen
import org.ecangi.agent.iaaa.deepmemory.DeepMemory
import org.ecangi.agent.iaaa.deepmemory.DeviceKey
import org.ecangi.agent.iaaa.deepmemory.FactStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

/**
 * Independent audit (Claude, item 3): EAG-011 on the memory screen for the actions the implementer's
 * test does not press: move to trash, confirm, add a profile line. With the phone key unavailable each one
 * must show the failure on screen, change nothing in the store or on disk, and keep what the owner typed.
 */
@RunWith(AndroidJUnit4::class)
class AuditEag011UiTest : InstrumentationBase() {
    @get:Rule val compose = createComposeRule()
    private val app get() = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
    private val error = "لم يُحفظ التغيير / Change not saved"
    private val tag = UUID.randomUUID().toString().take(6)

    /** Only this test's fact is visible, so each button pressed belongs to it. */
    @Before fun onlyOneVisibleFact() {
        DeviceKey.init(app)
        val store = DeepMemory.facts(app)
        store.all().forEach { check(store.trash(it.id)) { "could not clear an earlier fact" } }
    }

    @After fun keyBack() { DeviceKey.override = null }

    private fun fromDisk() = FactStore(File(app.filesDir, "deepmemory/facts.json")).all(includeTrashed = true)

    @Test fun trashFailureIsShownAndChangesNothing() {
        val seed = DeepMemory.facts(app).add("حقيقة للتدقيق $tag", FactStore.Kind.FACT, source = "owner",
            status = FactStore.Status.CONFIRMED)
        assertNotNull(seed)
        DeviceKey.override = { null }
        compose.setContent { DeepMemoryScreen(onDismiss = {}) }
        compose.onNodeWithText("سلة").performClick()
        compose.waitForIdle()
        compose.onNodeWithText(error).assertIsDisplayed()
        compose.onAllNodesWithText("حقيقة للتدقيق $tag", substring = true)[0].assertIsDisplayed()
        assertFalse(DeepMemory.facts(app).all(includeTrashed = true).first { it.id == seed!!.id }.trashed)
        DeviceKey.override = null
        assertFalse(fromDisk().first { it.id == seed!!.id }.trashed)
    }

    @Test fun confirmFailureIsShownAndTheFactStaysUnconfirmed() {
        val seed = DeepMemory.facts(app).add("حقيقة غير مؤكدة $tag", FactStore.Kind.FACT,
            status = FactStore.Status.PROVISIONAL)
        assertNotNull(seed)
        DeviceKey.override = { null }
        compose.setContent { DeepMemoryScreen(onDismiss = {}) }
        compose.onNodeWithText("تأكيد / Confirm").performClick()
        compose.waitForIdle()
        compose.onNodeWithText(error).assertIsDisplayed()
        compose.onNodeWithText("تأكيد / Confirm").assertIsDisplayed()
        assertEquals(FactStore.Status.PROVISIONAL,
            DeepMemory.facts(app).all().first { it.id == seed!!.id }.status)
        DeviceKey.override = null
        assertEquals(FactStore.Status.PROVISIONAL, fromDisk().first { it.id == seed!!.id }.status)
    }

    @Test fun addFailureKeepsTheTypedLineAndAddsNothing() {
        val line = "سطر جديد للبطاقة $tag"
        val before = DeepMemory.facts(app).all(includeTrashed = true).size
        DeviceKey.override = { null }
        compose.setContent { DeepMemoryScreen(onDismiss = {}) }
        compose.onNode(hasSetTextAction() and hasText("أضف سطراً / Add a line")).performTextInput(line)
        compose.onNodeWithText("إضافة / Add").performClick()
        compose.waitForIdle()
        compose.onNodeWithText(error).assertIsDisplayed()
        compose.onNode(hasSetTextAction() and hasText(line)).assertIsDisplayed()
        assertEquals(before, DeepMemory.facts(app).all(includeTrashed = true).size)
        DeviceKey.override = null
        assertFalse(fromDisk().any { it.text == line })
    }
}
