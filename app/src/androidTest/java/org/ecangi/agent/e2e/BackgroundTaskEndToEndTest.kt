package org.ecangi.agent.e2e

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.printToLog
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.AnnotatedString
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.test.StandardTestDispatcher
import org.ecangi.agent.cleanv2.CleanChatActivity
import org.ecangi.agent.cleanv2.tr
import org.ecangi.agent.iaaa.BackgroundTaskStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@OptIn(ExperimentalTestApi::class)
class BackgroundTaskEndToEndTest : InstrumentationBase() {
    // Queue recomposition after worker completions so Compose's test clock runs it on main.
    @get:org.junit.Rule(order = 2)
    val compose = createAndroidComposeRule<CleanChatActivity>(effectContext = StandardTestDispatcher())

    private fun awaitText(text: String, timeout: Long = 120_000L) {
        compose.waitUntil(timeout) {
            compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
        }
    }
    private fun createFromUi(lines: String) {
        // Enter the plan through the editor's semantics without opening a competing IME session.
        val editor = compose.onNode(hasSetTextAction())
        try {
            editor.performSemanticsAction(SemanticsActions.SetText) { setText ->
                assertTrue("The chat editor rejected the background plan", setText(AnnotatedString(lines)))
            }
        } catch (failure: AssertionError) {
            // Failure-only observations; do not wait for an editor or retry SetText.
            runCatching {
                val activity = compose.activity
                android.util.Log.e("EAGLE_BG_UI_DIAG", "focus=${activity.hasWindowFocus()} " +
                    "decorHeight=${activity.window.decorView.height} lifecycle=${activity.lifecycle.currentState}")
                val roots = compose.onAllNodes(isRoot(), useUnmergedTree = true).fetchSemanticsNodes().size
                android.util.Log.e("EAGLE_BG_UI_DIAG", "roots=$roots; editors=" +
                    compose.onAllNodes(hasSetTextAction(), useUnmergedTree = true).fetchSemanticsNodes().size)
                for (i in 0 until roots) {
                    compose.onAllNodes(isRoot(), useUnmergedTree = true)[i].printToLog("EAGLE_BG_UI_DIAG")
                }
            }.onFailure { android.util.Log.e("EAGLE_BG_UI_DIAG", "diagnostics unavailable", it) }
            throw failure
        }
        awaitText(lines)
        editor.assertTextEquals(lines)
        val create = compose.onNodeWithText(tr("مهمة خلفية"))
        create.assertIsDisplayed().assertIsEnabled()
        EmulatorEvidence.capture("01_three_line_plan_entered")
        create.performClick()
        EmulatorEvidence.capture("02_task_created")
    }

    @Test fun threeStepBackgroundTaskCompletesWithCheckpointTimestamps() {
        useFake(FakeModelProvider.Mode.FACT)
        val unique = "TASK-COMPLETE-${System.nanoTime()}"
        val instructions = listOf("$unique A", "$unique B", "$unique C")
        createFromUi(instructions.joinToString("\n"))
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
        val store = BackgroundTaskStore(app.filesDir)
        try {
            compose.waitUntil(150_000L) {
                store.list().any { task -> task.steps.size == 3 &&
                    task.steps.first().instruction.startsWith(unique) &&
                    task.state == BackgroundTaskStore.State.COMPLETED &&
                    task.steps.all { it.completedAt != null && it.citations.isNotEmpty() } }
            }
        } catch (e: androidx.compose.ui.test.ComposeTimeoutException) {
            throw AssertionError("Task state at timeout: " +
                store.list().filter { it.steps.firstOrNull()?.instruction?.startsWith(unique) == true }, e)
        }
        EmulatorEvidence.capture("03_all_three_checkpoints_completed")
        // Panel refreshes every 1.5 sec, then the actual UI must display timestamps.
        awaitText(tr("المهام المكتملة"))
        awaitText(tr("مكتملة · عدد الخطوات %s", 3))
        awaitText(tr("اكتملت: %s", "").trim())
        EmulatorEvidence.capture("04_completed_panel_with_times")
        val task = store.list().first { it.steps.first().instruction.startsWith(unique) }
        assertEquals(instructions, task.steps.map { it.instruction })
        assertEquals(3, task.steps.count { it.completedAt != null })
    }

    @Test fun stoppingBackgroundTaskShowsCancelledSectionAndAcknowledgement() {
        useFake(FakeModelProvider.Mode.WAIT_FOR_STOP)
        val unique = "TASK-STOP-${System.nanoTime()}"
        createFromUi("$unique A\n$unique B\n$unique C")
        awaitText(unique)
        awaitText(tr("المهام غير المكتملة"))
        EmulatorEvidence.capture("03_active_task_in_panel")
        compose.onNode(hasText(tr("إيقاف")) and hasAnyAncestor(isDialog())).assertIsDisplayed().assertIsEnabled().performClick()
        awaitText(tr("تم إيقاف المهمة"))
        awaitText(tr("المهام الموقوفة"))
        EmulatorEvidence.capture("04_stop_confirmed_and_cancelled")
        val store = BackgroundTaskStore(InstrumentationRegistry.getInstrumentation()
            .targetContext.applicationContext.filesDir)
        compose.waitUntil(30_000L) {
            store.list().any { it.steps.first().instruction.startsWith(unique) &&
                it.state == BackgroundTaskStore.State.CANCELLED }
        }
        EmulatorEvidence.capture("05_cancelled_persisted")
    }
}
