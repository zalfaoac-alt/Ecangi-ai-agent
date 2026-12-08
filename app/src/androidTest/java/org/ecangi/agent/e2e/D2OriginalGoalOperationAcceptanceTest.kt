package org.ecangi.agent.e2e

import androidx.compose.ui.test.*
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.ecangi.agent.R
import org.ecangi.agent.cleanv2.CleanChatActivity
import org.ecangi.agent.iaaa.ArithmeticNativeTool
import org.ecangi.agent.iaaa.execution.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class D2OriginalGoalOperationAcceptanceTest : InstrumentationBase() {
    @get:Rule(order = 2) val compose = createAndroidComposeRule<CleanChatActivity>()

    @Test fun matchingGoalTitlesStillShowTheActualExecutedOperationAndResult() = runBlocking<Unit> {
        useFake(FakeModelProvider.Mode.PLAIN_PROSE)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val store = ExecutionTasks.store(context)
        val goal = "Multiply 17 by 21"
        val plan = TaskPlanner.check(
            """{"goal":"$goal","steps":[{"title":"$goal","tool":"arithmetic","args":{"operation":"add","a":17,"b":21},"check":"correct product"}]}""",
            setOf("arithmetic")
        ) as TaskPlanner.Result.Ok
        val task = store.create(plan.goal, goal, plan.steps)
        try {
            requireNotNull(store.apply(task.id, TaskMachine.Event.QUEUE))
            val actual = ArithmeticNativeTool()
            val outcome = TaskRunner.advance(store, task.id, "D2-android-receipt",
                TaskRunner.Env(attended = true, stopped = false, now = System.currentTimeMillis())) { name, input ->
                assertEquals("arithmetic", name)
                assertEquals("add", input.getString("operation"))
                true to actual.execute(input)
            }
            assertEquals(TaskRunner.Outcome.COMPLETED, outcome)
            val result = requireNotNull(store.get(task.id))
            assertEquals(result.goal, result.ownerText)
            assertEquals(38, JSONObject(result.steps.single().output).getInt("result"))
            assertFalse(result.resultConfirmed)
            val finished = context.getString(R.string.eagle_chat_long_finished, 1)
            compose.waitUntil(12_000) { compose.onAllNodesWithText(finished, substring = true).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("eagle-long-task-status").performClick()
            compose.waitUntil(12_000) {
                compose.onAllNodesWithText("عرض نتائج الأدوات").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("عرض نتائج الأدوات").performClick()
            compose.onNodeWithTag("eagle-long-task-receipt").performScrollTo().assertIsDisplayed().assertTextContains("38", substring = true)
            compose.onNodeWithText("17 + 21 = 38").performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("النتيجة صحيحة، تابع").performScrollTo().assertIsDisplayed()
            assertFalse(requireNotNull(store.get(task.id)).resultConfirmed)
            EmulatorEvidence.capturePixels("executed_arithmetic_equation",
                compose.onNodeWithTag("eagle-long-task-dialog").captureToImage().asAndroidBitmap())
        } finally {
            val current = store.get(task.id)
            if (current?.state?.terminal == false) store.apply(task.id, TaskMachine.Event.CANCEL)
            store.delete(task.id)
        }
    }
}
