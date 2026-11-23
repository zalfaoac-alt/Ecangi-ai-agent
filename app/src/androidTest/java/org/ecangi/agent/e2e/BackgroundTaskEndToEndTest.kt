package org.ecangi.agent.e2e

import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.ecangi.agent.cleanv2.CleanChatActivity
import org.ecangi.agent.iaaa.BackgroundTaskStore
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BackgroundTaskEndToEndTest : InstrumentationBase() {
    @get:org.junit.Rule(order = 2) val compose = createAndroidComposeRule<CleanChatActivity>()

    private fun awaitText(text: String, timeout: Long = 120_000L) {
        compose.waitUntil(timeout) {
            compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
        }
    }
    private fun createFromUi(lines: String) {
        compose.onNodeWithText("Message Ignacio...").performTextInput(lines)
        EmulatorEvidence.capture("01_three_line_plan_entered")
        compose.onNodeWithText("مهمة خلفية").performClick()
        EmulatorEvidence.capture("02_task_created")
    }

    @Test fun threeStepBackgroundTaskCompletesWithCheckpointTimestamps() {
        useFake(FakeModelProvider.Mode.FACT)
        val unique = "TASK-COMPLETE-${System.nanoTime()}"
        createFromUi("$unique A\n$unique B\n$unique C")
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
        awaitText("المهام المكتملة")
        awaitText("مكتملة · 3 خطوات")
        awaitText("اكتملت:")
        EmulatorEvidence.capture("04_completed_panel_with_times")
        val task = store.list().first { it.steps.first().instruction.startsWith(unique) }
        assertEquals(3, task.steps.count { it.completedAt != null })
    }

    @Test fun stoppingBackgroundTaskShowsCancelledSectionAndAcknowledgement() {
        useFake(FakeModelProvider.Mode.WAIT_FOR_STOP)
        val unique = "TASK-STOP-${System.nanoTime()}"
        createFromUi("$unique A\n$unique B\n$unique C")
        awaitText(unique)
        EmulatorEvidence.capture("03_active_task_in_panel")
        compose.onNodeWithText("إيقاف").performClick()
        awaitText("تم إيقاف المهمة")
        awaitText("المهام الموقوفة")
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
