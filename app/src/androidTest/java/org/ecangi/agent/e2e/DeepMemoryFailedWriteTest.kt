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
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.printToLog
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.ecangi.agent.cleanv2.components.DeepMemoryScreen
import org.ecangi.agent.cleanv2.tr
import org.ecangi.agent.iaaa.deepmemory.DeepMemory
import org.ecangi.agent.iaaa.deepmemory.DeviceKey
import org.ecangi.agent.iaaa.deepmemory.FactDatabase
import org.ecangi.agent.iaaa.deepmemory.FactStore
import org.ecangi.agent.iaaa.deepmemory.SqlPort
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
    private val writeError = tr("لم يُحفظ التغيير")

    /** The owner scrolls the dialog to its Save button, then taps it; the test does the same. */
    private fun saveButton() = compose.onNodeWithText(tr("حفظ")).also { it.performScrollTo() }

    /** Every window the compose rule can see (the activity and its dialog), logged as evidence when an assertion fails. */
    private fun <T> evidence(block: () -> T): T = try { block() } catch (e: AssertionError) {
        val roots = compose.onAllNodes(isRoot(), useUnmergedTree = true).fetchSemanticsNodes().size
        for (i in 0 until roots) compose.onAllNodes(isRoot(), useUnmergedTree = true)[i].printToLog("MEMORY_DIAG_$i")
        throw e
    }

    private var second: SqlPort? = null

    /**
     * Makes every update of a stored fact fail inside the real database (a trigger that aborts it), the way a full disk
     * or a locked file would. The facts live in rows now, so withdrawing the memory key no longer stops a store that is
     * already open; this injects the failure where it really happens, and removing it is "the problem is fixed".
     */
    private fun writesFail(on: Boolean) {
        val port = second ?: FactDatabase.openPort(app.noBackupFilesDir, DeviceKey.get()!!).also { second = it }
        port.exec(if (on) "CREATE TRIGGER IF NOT EXISTS inject_fail BEFORE UPDATE ON facts BEGIN " +
            "SELECT RAISE(ABORT, 'injected write failure'); END" else "DROP TRIGGER IF EXISTS inject_fail", emptyArray())
    }

    /** What earlier tests left in this shared memory would stand above the row under test. */
    @org.junit.Before fun onlyThisRow() { DeviceKey.init(app); DeepMemory.facts(app).run { all().forEach { trash(it.id) } } }

    @After fun restoreWrites() { runCatching { writesFail(false) }; DeviceKey.override = null }

    @Test fun failedEditKeepsDraftOpenAndStoredTruthUnchanged() {
        DeviceKey.init(app)
        val store = DeepMemory.facts(app)
        val seed = store.add(original, FactStore.Kind.FACT)
        assertNotNull("seed must be written while the key works", seed)

        // Every write must fail closed.
        writesFail(true)
        compose.setContent { DeepMemoryScreen(onDismiss = {}) }
        compose.waitForIdle()
        compose.onAllNodesWithText(tr("تعديل")).onFirst().performScrollTo().performClick()
        compose.onNode(hasSetTextAction() and hasText(original)).performTextReplacement(edited)
        saveButton().performClick()
        compose.waitForIdle()

        // 1) the editor stays open with the owner's draft (not discarded, not shown as saved)
        evidence { compose.onNode(hasSetTextAction() and hasText(edited)).performScrollTo().assertIsDisplayed() }
        saveButton().assertIsDisplayed()
        // 2) verify the exact owner-visible message without relying on a transient Toast.
        evidence { compose.onNodeWithText(writeError).assertIsDisplayed() }
        // 3) stored truth is unchanged (memory and cache)
        val truth = DeepMemory.facts(app).all(includeTrashed = true).first { it.id == seed!!.id }
        assertEquals(original, truth.text)

        // 4) cancel: the row shows the stored text, never the failed draft
        compose.onNodeWithText(tr("إلغاء")).performClick()
        compose.waitForIdle()
        compose.onAllNodesWithText(edited, substring = true).assertCountEquals(0)
        compose.onAllNodesWithText(original, substring = true).onFirst().assertIsDisplayed()
    }

    @Test fun sameEditSucceedsOnceKeyIsBack() {
        DeviceKey.init(app)
        val store = DeepMemory.facts(app)
        val seed = store.add(original, FactStore.Kind.FACT)
        assertNotNull(seed)
        // Keep the same draft across failure and a successful explicit retry.
        compose.setContent { DeepMemoryScreen(onDismiss = {}) }
        compose.waitForIdle()
        compose.onAllNodesWithText(tr("تعديل")).onFirst().performScrollTo().performClick()
        compose.onNode(hasSetTextAction() and hasText(original)).performTextReplacement(edited)
        writesFail(true)
        saveButton().performClick()
        // Diagnosis only (same assertion): if it fails, the whole UI tree is logged so the cause is evidence, not a guess.
        evidence { compose.onNodeWithText(writeError).assertIsDisplayed() }
        writesFail(false)
        saveButton().performClick()
        compose.waitForIdle()
        compose.onNodeWithText(writeError).assertDoesNotExist()
        assertEquals(edited, DeepMemory.facts(app).all(includeTrashed = true).first { it.id == seed!!.id }.text)
        compose.onAllNodesWithText(edited, substring = true).onFirst().assertIsDisplayed()
    }
}
