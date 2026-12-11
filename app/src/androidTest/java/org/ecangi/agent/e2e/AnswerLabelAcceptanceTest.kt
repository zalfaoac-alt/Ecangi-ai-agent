package org.ecangi.agent.e2e

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.ecangi.agent.R
import org.ecangi.agent.cleanv2.CleanChatActivity
import org.ecangi.agent.iaaa.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/** Actual persisted note, native recall receipt and production chat rendering; no provider network. */
@RunWith(AndroidJUnit4::class)
class AnswerLabelAcceptanceTest : InstrumentationBase() {
    @get:Rule(order = 2) val compose = createAndroidComposeRule<CleanChatActivity>()
    private val app get() = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
    private val key = "answer label fixture"
    private val fact = "Indigo orchard fixture"
    private val question = "ما الذي حفظته عن اختبار الذاكرة؟"
    private val answer = "المعلومة المحفوظة: Indigo orchard fixture"

    @Test fun successfulNativeRecallShowsMemoryLabelAndSurvivesRecreation() {
        val memory = MemoryProvider.getOrInit { File(app.filesDir, "sovereign_memory.json") }
        val receiptSeen = AtomicBoolean(false)
        runBlocking { memory.remember(key, fact) }
        try {
            useFake(FakeModelProvider.Mode.ENVELOPE_CHAT)
            ModelProviderFactory.modelOverride = { object : LLMProvider {
                override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
                    val rows = (0 until messages.length()).mapNotNull { messages.optJSONObject(it) }
                    val receipts = rows.filter { it.optString("role") == "tool" }
                    if (rows.lastOrNull()?.optString("content") == question && receipts.isEmpty())
                        return ModelTurn(null, listOf(NativeToolCall("memory-label-recall", "recall",
                            JSONObject().put("key", key).toString())), finishReason = "tool_calls")
                    if (receipts.any { row ->
                        val wrapper = JSONObject(row.getString("content"))
                        wrapper.optBoolean("success") && wrapper.optString("output").contains(fact)
                    }) receiptSeen.set(true)
                    return ModelTurn(JSONObject().put("mode", "chat").put("answer", answer)
                        .put("citations", JSONArray()).put("claimed_actions", JSONArray()).toString(), finishReason = "stop")
                }
            } }
            compose.onNodeWithText("Message Eagle...").performTextInput(question)
            val button = compose.onNodeWithContentDescription("Send")
            var last: androidx.compose.ui.geometry.Rect? = null
            var still = System.nanoTime()
            compose.waitUntil(10_000L) {
                val now = button.fetchSemanticsNode().boundsInRoot
                if (now != last) { last = now; still = System.nanoTime() }
                System.nanoTime() - still > 600_000_000L
            }
            button.assertIsDisplayed().performClick()
            compose.waitUntil(45_000L) {
                compose.onAllNodesWithText(answer, substring = true).fetchSemanticsNodes().isNotEmpty()
            }
            assertTrue("The real native recall must return the saved note", receiptSeen.get())
            compose.onNodeWithText("من ذاكرتك", substring = true).assertIsDisplayed()
            compose.onNodeWithText(app.getString(R.string.label_general_answer)).assertDoesNotExist()
            compose.waitUntil(45_000L) {
                org.ecangi.agent.cleanv2.ChatHistoryManager.loadSessions(app)
                    .any { it.messages.lastOrNull()?.role == "assistant" }
            }
            compose.activityRule.scenario.recreate()
            compose.onNodeWithText("من ذاكرتك", substring = true).assertIsDisplayed()
            compose.onNodeWithText(app.getString(R.string.label_general_answer)).assertDoesNotExist()
        } finally {
            runBlocking { memory.forgetKey(key) }
        }
    }
}
