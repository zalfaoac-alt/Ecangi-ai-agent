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
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.RootMatchers.isPlatformPopup
import androidx.test.espresso.matcher.ViewMatchers.isDisplayed
import androidx.test.espresso.matcher.ViewMatchers.withText
import org.hamcrest.Matchers.containsString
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
class AuditEag011DeepMemoryFailedWriteTest : InstrumentationBase() {
    @get:Rule val compose = createComposeRule()
    private val app get() = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
    private val original = "الاجتماع يوم الخميس"
    private val edited = "الاجتماع يوم الجمعة"

    @After fun restoreKey() { DeviceKey.override = null }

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
        // 2) the owner is told it was not saved
        // Toast lives in a platform popup window: find it there (poll up to 8 s).
        val deadline = System.currentTimeMillis() + 8_000
        var toastShown = false
        while (!toastShown && System.currentTimeMillis() < deadline) {
            toastShown = runCatching {
                onView(withText(containsString("Change not saved"))).inRoot(isPlatformPopup())
                    .check(matches(isDisplayed()))
            }.isSuccess
            if (!toastShown) Thread.sleep(200)
        }
        assertTrue("toast must say the change was not saved", toastShown)
        // 3) stored truth is unchanged (memory and cache)
        val truth = DeepMemory.facts(app).all(includeTrashed = true).first { it.id == seed!!.id }
        assertEquals(original, truth.text)

        // 4) cancel: the row shows the stored text, never the failed draft
        compose.onNodeWithText("إلغاء / Cancel").performClick()
        compose.waitForIdle()
        compose.onAllNodesWithText(edited, substring = true).assertCountEquals(0)
        compose.onAllNodesWithText(original, substring = true).onFirst().assertIsDisplayed()
    }

    @Test fun sameEditSucceedsOnceKeyIsBack() {
        DeviceKey.init(app)
        val store = DeepMemory.facts(app)
        val seed = store.add(original, FactStore.Kind.FACT)
        assertNotNull(seed)
        // control: with the key working, the very same edit is saved and displayed
        compose.setContent { DeepMemoryScreen(onDismiss = {}) }
        compose.waitForIdle()
        compose.onAllNodesWithText("تعديل").onFirst().performClick()
        compose.onNode(hasSetTextAction() and hasText(original)).performTextReplacement(edited)
        compose.onNodeWithText("حفظ / Save").performClick()
        compose.waitForIdle()
        assertEquals(edited, DeepMemory.facts(app).all(includeTrashed = true).first { it.id == seed!!.id }.text)
        compose.onAllNodesWithText(edited, substring = true).onFirst().assertIsDisplayed()
    }
}
