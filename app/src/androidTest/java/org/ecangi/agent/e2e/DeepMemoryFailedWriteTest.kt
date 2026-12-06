package org.ecangi.agent.e2e

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.ecangi.agent.cleanv2.components.DeepMemoryScreen
import org.ecangi.agent.iaaa.deepmemory.DeepMemory
import org.ecangi.agent.iaaa.deepmemory.DeviceKey
import org.ecangi.agent.iaaa.deepmemory.FactStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * EAG-011 on a real emulator: the memory screen must not show a failed edit as saved.
 * Failure is injected by making the phone's memory key unavailable (writes then fail closed).
 */
@RunWith(AndroidJUnit4::class)
class DeepMemoryFailedWriteTest : InstrumentationBase() {
    @get:Rule val compose = createComposeRule()
    private val app get() = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
    private val original = "الاجتماع يوم الخميس"
    private val edited = "الاجتماع يوم الجمعة"
    private val writeError = "لم يُحفظ التغيير / Change not saved"

    @After fun restoreKey() { DeviceKey.override = null }

    /** Facts left by earlier tests are moved to the trash first, so "the first تعديل" is this test's fact. */
    @org.junit.Before fun onlyThisTestsFactIsVisible() {
        DeviceKey.init(app)
        val store = DeepMemory.facts(app)
        store.all().forEach { check(store.trash(it.id)) { "could not clear an earlier fact" } }
    }

    @Test fun failedEditKeepsDraftOpenAndStoredTruthUnchanged() {
        DeviceKey.init(app)
        val store = DeepMemory.facts(app)
        val seed = store.add(original, FactStore.Kind.FACT)
        assertNotNull("seed must be written while the key works", seed)

        // Memory key unavailable: every write must fail closed.
        DeviceKey.override = { null }
        compose.setContent { DeepMemoryScreen(onDismiss = {}) }
        compose.waitForIdle()
        compose.onAllNodesWithText("تعديل").onFirst().performClick()
        compose.onNode(hasSetTextAction() and hasText(original)).performTextReplacement(edited)
        compose.onNodeWithText("حفظ / Save").performClick()
        compose.waitForIdle()

        // 1) the editor stays open with the owner's draft (not discarded, not shown as saved)
        compose.onNode(hasSetTextAction() and hasText(edited)).assertIsDisplayed()
        compose.onNodeWithText("حفظ / Save").assertIsDisplayed()
        // 2) verify the exact owner-visible message without relying on a transient Toast.
        compose.onNodeWithText(writeError).assertIsDisplayed()
        // 3) stored truth is unchanged (memory and cache)
        val truth = DeepMemory.facts(app).all(includeTrashed = true).first { it.id == seed!!.id }
        assertEquals(original, truth.text)

        // 4) cancel: the row shows the stored text, never the failed draft
        compose.onNodeWithText("إلغاء / Cancel").performClick()
        compose.waitForIdle()
        compose.onAllNodesWithText(edited, substring = true).assertCountEquals(0)
        compose.onAllNodesWithText(original, substring = true).onFirst().assertIsDisplayed()
        // 5) the draft was abandoned, so the failure notice goes with it
        compose.onNodeWithText(writeError).assertDoesNotExist()
    }

    @Test fun sameEditSucceedsOnceKeyIsBack() {
        DeviceKey.init(app)
        val store = DeepMemory.facts(app)
        val seed = store.add(original, FactStore.Kind.FACT)
        assertNotNull(seed)
        // Keep the same draft across failure and a successful explicit retry.
        compose.setContent { DeepMemoryScreen(onDismiss = {}) }
        compose.waitForIdle()
        compose.onAllNodesWithText("تعديل").onFirst().performClick()
        compose.onNode(hasSetTextAction() and hasText(original)).performTextReplacement(edited)
        DeviceKey.override = { null }
        compose.onNodeWithText("حفظ / Save").performClick()
        compose.onNodeWithText(writeError).assertIsDisplayed()
        DeviceKey.override = null
        compose.onNodeWithText("حفظ / Save").performClick()
        compose.waitForIdle()
        compose.onNodeWithText(writeError).assertDoesNotExist()
        assertEquals(edited, DeepMemory.facts(app).all(includeTrashed = true).first { it.id == seed!!.id }.text)
        compose.onAllNodesWithText(edited, substring = true).onFirst().assertIsDisplayed()
    }
}
