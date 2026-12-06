package org.ecangi.agent.e2e

import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.ecangi.agent.R
import org.ecangi.agent.cleanv2.CleanChatActivity
import org.ecangi.agent.iaaa.ArithmeticNativeTool
import org.ecangi.agent.iaaa.execution.ExecutionStore
import org.ecangi.agent.iaaa.execution.ExecutionTasks
import org.ecangi.agent.iaaa.execution.TaskMachine
import org.ecangi.agent.iaaa.execution.TaskRunner
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class PersistentTaskVisibilityAcceptanceTest : InstrumentationBase() {
    @get:Rule(order = 2) val compose = createAndroidComposeRule<CleanChatActivity>()
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun awaitContains(text: String) {
        try {
            compose.waitUntil(12_000) {
                compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
            }
        } catch (timeout: ComposeTimeoutException) {
            for (tag in listOf("eagle-long-task-dialog", "eagle-home-task-list", "eagle-long-task-status")) {
                val count = compose.onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes().size
                android.util.Log.e("EagleTaskUi", "$tag nodes=$count")
            }
            throw timeout
        }
    }

    @Test fun durableTaskCompletionAndActualToolResultAppearWithoutNotification() = runBlocking<Unit> {
        val store = ExecutionTasks.store(context)
        val goal = "Stored arithmetic " + UUID.randomUUID().toString().take(8)
        val args = """{"operation":"multiply","a":17,"b":21}"""
        val task = store.create(goal, "Run local arithmetic", listOf(
            ExecutionStore.Step("calculation", "حساب محلي", "arithmetic", args, "number returned")
        ))
        var stage = "home-pending"
        try {
            requireNotNull(store.apply(task.id, TaskMachine.Event.QUEUE))
            awaitContains(context.getString(R.string.eagle_chat_long_active, 1))
            compose.onNodeWithTag("eagle-long-task-status").assertIsDisplayed()
            awaitContains(goal)
            compose.onNodeWithTag("eagle-home-task-list").assertIsDisplayed()
            compose.onNodeWithText(goal).assertIsDisplayed()
            compose.onNodeWithText(context.getString(R.string.eagle_home_task_progress, 0, 1)).assertIsDisplayed()
            compose.onNodeWithTag("eagle-long-task-receipt").assertDoesNotExist()
            val tool = ArithmeticNativeTool()
            val outcome = TaskRunner.advance(store, task.id, "ui-acceptance",
                TaskRunner.Env(attended = true, stopped = false, now = System.currentTimeMillis())) { _, input ->
                true to tool.execute(input)
            }
            assertEquals(TaskRunner.Outcome.COMPLETED, outcome)
            awaitContains(context.getString(R.string.eagle_chat_long_finished, 1))
            awaitContains(context.getString(R.string.eagle_home_task_progress, 1, 1))
            compose.onNodeWithText(context.getString(R.string.eagle_home_task_verified)).assertIsDisplayed()
            EmulatorEvidence.capture("home_task_verified_progress")
            stage = "open-results"
            compose.onNodeWithTag("eagle-long-task-status").performClick()
            awaitContains(goal)
            compose.onNodeWithText(goal).assertIsDisplayed()
            compose.onNodeWithTag("eagle-long-task-receipt").assertDoesNotExist()
            compose.onNodeWithText("عرض نتائج الأدوات").performClick()
            awaitContains("357")
            compose.onNodeWithTag("eagle-long-task-receipt").assertIsDisplayed()
            EmulatorEvidence.capture("persistent_task_real_receipt")
            // A destroyed screen must unregister cleanly; the rebuilt screen reads the same stored result.
            stage = "recreated-results"
            compose.activityRule.scenario.recreate()
            awaitContains(context.getString(R.string.eagle_chat_long_finished, 1))
            compose.onNodeWithTag("eagle-long-task-status").performClick()
            awaitContains(goal)
            compose.onNodeWithTag("eagle-long-task-receipt").assertDoesNotExist()
            compose.onNodeWithText("عرض نتائج الأدوات").performClick()
            awaitContains("357")
            compose.onNodeWithTag("eagle-long-task-receipt").assertIsDisplayed()
        } catch (failure: Throwable) {
            runCatching {
                val saved = store.get(task.id)
                val viewport = compose.onAllNodes(hasTestTag("eagle-d0-task-viewport"), useUnmergedTree = true)
                    .fetchSemanticsNodes().map { it.boundsInRoot.toString() }
                val visibleGoal = compose.onAllNodesWithText(goal, substring = true, useUnmergedTree = true)
                    .fetchSemanticsNodes().size
                android.util.Log.e("EagleD0TaskRead", "before cleanup: activity=${compose.activityRule.scenario.state} viewport=$viewport goalNodes=$visibleGoal")
                runCatching { EmulatorEvidence.capture("98_before_fixture_cleanup") }
                val empty = compose.onAllNodesWithText("لا توجد مهام", substring = true, useUnmergedTree = true)
                    .fetchSemanticsNodes().size
                val readError = compose.onAllNodesWithText("تعذّر فتح مخزن المهام", substring = true, useUnmergedTree = true)
                    .fetchSemanticsNodes().size
                android.util.Log.e("EagleTaskUi", "failed stage=$stage storeState=${saved?.state} " +
                    "hasReceipt=${saved?.steps?.any { it.output.isNotBlank() }} emptyDialog=$empty readError=$readError")
            }
            throw failure
        } finally {
            val current = store.get(task.id)
            if (current?.state?.terminal == false) store.apply(task.id, TaskMachine.Event.CANCEL)
            store.delete(task.id)
        }
    }
    @Test fun completedButUnverifiedWorkNeverFillsTheHomeProgressBar() = runBlocking<Unit> {
        val store = ExecutionTasks.store(context)
        val goal = "Unverified fixture " + UUID.randomUUID().toString().take(8)
        // Synthetic executor only: no network or Android Intent.
        val task = store.create(goal, "fixture", listOf(
            ExecutionStore.Step("sample", "fixture step", "youtube_video", "{}", "independent evidence")
        ))
        try {
            requireNotNull(store.apply(task.id, TaskMachine.Event.QUEUE))
            val outcome = TaskRunner.advance(store, task.id, "ui-unverified",
                TaskRunner.Env(attended = true, stopped = false, now = System.currentTimeMillis())) { _, _ ->
                true to """{"synthetic":true}"""
            }
            assertEquals(TaskRunner.Outcome.COMPLETED, outcome)
            val label = context.getString(R.string.eagle_home_task_unverified)
            awaitContains(label)
            compose.onNodeWithText(goal).assertIsDisplayed()
            compose.onNodeWithText(label).assertIsDisplayed()
            compose.onNodeWithText(context.getString(R.string.eagle_home_task_progress, 0, 1)).assertIsDisplayed()
            compose.onNodeWithText(context.getString(R.string.eagle_home_task_progress, 1, 1)).assertDoesNotExist()
        } finally {
            val current = store.get(task.id)
            if (current?.state?.terminal == false) store.apply(task.id, TaskMachine.Event.CANCEL)
            store.delete(task.id)
        }
    }

}
