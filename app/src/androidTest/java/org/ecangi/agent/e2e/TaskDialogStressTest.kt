package org.ecangi.agent.e2e

import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.printToLog
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.ecangi.agent.cleanv2.CleanChatActivity
import org.ecangi.agent.iaaa.ArithmeticNativeTool
import org.ecangi.agent.iaaa.execution.ExecutionStore
import org.ecangi.agent.iaaa.execution.ExecutionTasks
import org.ecangi.agent.iaaa.execution.TaskMachine
import org.ecangi.agent.iaaa.execution.TaskRunner
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

/** Repeats the task dialog open / receipts / close / recreate cycle. Before the main-thread fix this crashed ("layout state is not idle") or lost the dialog content in about one of four stress runs. */
@RunWith(AndroidJUnit4::class)
class TaskDialogStressTest : InstrumentationBase() {
    @get:Rule(order = 2) val compose = createAndroidComposeRule<CleanChatActivity>()
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private fun await(text: String) = try { compose.waitUntil(12_000) {
        compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() } }
    catch (t: Throwable) {
        runCatching { compose.onAllNodes(androidx.compose.ui.test.isRoot()).printToLog("EagleDiagTree", 30) }
            .onFailure { android.util.Log.e("EagleDiagTree", "tree dump failed", it) }
        throw t
    }

    @Test fun dialogCycleRepeated() = runBlocking<Unit> {
        val store = ExecutionTasks.store(context)
        val goal = "Stress arithmetic " + UUID.randomUUID().toString().take(8)
        val task = store.create(goal, "Run local arithmetic", listOf(ExecutionStore.Step("calculation", "حساب محلي",
            "arithmetic", """{"operation":"multiply","a":17,"b":21}""", "number returned")))
        try {
            requireNotNull(store.apply(task.id, TaskMachine.Event.QUEUE))
            val tool = ArithmeticNativeTool()
            TaskRunner.advance(store, task.id, "stress", TaskRunner.Env(attended = true, stopped = false,
                now = System.currentTimeMillis())) { _, input -> true to tool.execute(input) }
            await("منتهية")
            repeat(30) { i ->
                compose.onNodeWithTag("eagle-long-task-status").performClick()
                await(goal)
                compose.onNodeWithText("عرض نتائج الأدوات").performClick()
                await("357")
                if (i % 3 == 2) compose.activityRule.scenario.recreate()
                else compose.onNodeWithText("إغلاق").performClick()
                await("منتهية")
            }
        } finally {
            if (store.get(task.id)?.state?.terminal == false) store.apply(task.id, TaskMachine.Event.CANCEL)
            store.delete(task.id)
        }
    }
}
