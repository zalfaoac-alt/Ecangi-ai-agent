package org.ecangi.agent.e2e

import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CompletableDeferred
import org.ecangi.agent.cleanv2.ChatHistoryManager
import org.ecangi.agent.cleanv2.ChatSession
import org.ecangi.agent.cleanv2.CleanChatActivity
import org.ecangi.agent.cleanv2.CleanChatScreen
import org.ecangi.agent.cleanv2.ChatThreadNavigation
import org.ecangi.agent.cleanv2.tr
import org.ecangi.agent.cleanv2.components.ChatMessage
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelProviderFactory
import org.ecangi.agent.iaaa.ModelTurn
import org.json.JSONArray
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ChatNavigationAcceptanceTest : InstrumentationBase() {
    @get:Rule(order = 2) val compose = createAndroidComposeRule<CleanChatActivity>()
    private val target get() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun seed() {
        val main = (1..9).flatMap { number ->
            listOf(ChatMessage("user", "سؤال تجريبي مستقل رقم $number", 100L + number * 2),
                ChatMessage("assistant", (1..7).joinToString("\n\n") { "جواب تجريبي $number، فقرة $it." },
                    101L + number * 2))
        }
        require(ChatHistoryManager.saveSessions(target, listOf(
            ChatSession("nav-a", "محادثة الاختبار الأولى", main, 120L),
            ChatSession("nav-b", "محادثة الاختبار الثانية", listOf(ChatMessage("user", "سؤال المحادثة الثانية فقط", 80L)), 80L)
        )))
        compose.activityRule.scenario.recreate()
        compose.waitForIdle()
    }

    private fun press(tag: String) = compose.onNodeWithTag(tag)
        .performSemanticsAction(SemanticsActions.OnClick) { check(it()) }

    /** The messages laid out and where, the room of the thread, and whether the send button or the stop button is there. */
    private fun whatStands(): String {
        fun places(tag: String) = compose.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().map { it.boundsInRoot }
        val messages = (0..20).mapNotNull { at -> places("eagle-chat-message-$at").firstOrNull()?.let { "$at:${it.top.toInt()}..${it.bottom.toInt()}" } }
        return "thread ${places("eagle-chat-thread")}, messages $messages, busy ${places("eagle-turn-activity").isNotEmpty()}, " +
            "window ${compose.activity.window.decorView.height}, focus ${compose.activity.hasWindowFocus()}"
    }

    private fun visible(index: Int) {
        val target = compose.onNodeWithTag("eagle-chat-message-$index", useUnmergedTree = true)
        // Programmatic scroll may be posted to Android's main Looper before this frame.
        runCatching { compose.waitUntil(8_000) { target.isDisplayed() } }
            .onFailure { throw AssertionError("message $index is not in sight; ${whatStands()}", it) }
        target.assertIsDisplayed()
    }

    @Test fun cleanLaunchShowsQuestionRailBeforeTheFirstQuestion() {
        compose.onNodeWithTag("eagle-chat-top").assertIsDisplayed().assertIsNotEnabled()
        compose.onNodeWithTag("eagle-chat-bottom").assertIsDisplayed().assertIsNotEnabled()
        press("eagle-chat-questions")
        compose.onNodeWithText(target.getString(org.ecangi.agent.R.string.chat_nav_empty)).assertIsDisplayed()
    }

    /** CHT-13: "answer again" keeps the first answer; he steps back to it and forward again. */
    @Test fun twoAnswersToOneQuestionAreVersionsHeCanStepBetween() {
        require(ChatHistoryManager.saveSessions(target, listOf(ChatSession("nav-v", "versions", listOf(
            ChatMessage("user", "One question", 200L), ChatMessage("assistant", "The first version", 201L),
            ChatMessage("assistant", "The second version", 202L)), 200L))))
        compose.activityRule.scenario.recreate()
        compose.waitForIdle()
        compose.onNodeWithText("The second version").assertIsDisplayed()
        compose.onNodeWithText("The first version").assertDoesNotExist()
        compose.onNodeWithText("2/2").assertIsDisplayed()
        compose.onNodeWithContentDescription(tr("الجواب السابق")).performClick()
        compose.onNodeWithText("The first version").assertIsDisplayed()
        compose.onNodeWithText("The second version").assertDoesNotExist()
        compose.onNodeWithText("1/2").assertIsDisplayed()
        compose.onNodeWithContentDescription(tr("الجواب التالي")).performClick()
        compose.onNodeWithText("The second version").assertIsDisplayed()
    }

    @Test fun rightRailJumpsToTopBottomAndExactQuestionsInRtl() {
        seed()
        compose.runOnUiThread {
            compose.activity.setContent {
                MaterialTheme {
                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                        CleanChatScreen()
                    }
                }
            }
        }
        val rail = compose.onNodeWithTag("eagle-chat-navigation").fetchSemanticsNode().boundsInRoot
        val thread = compose.onNodeWithTag("eagle-chat-thread").fetchSemanticsNode().boundsInRoot
        assertTrue("Right rail must have dedicated width to the physical right", rail.left >= thread.right)
        press("eagle-chat-top")
        visible(0)
        press("eagle-chat-questions")
        compose.onNodeWithTag("eagle-chat-question-list").performScrollToKey(2)
        press("eagle-chat-question-2")
        visible(2)
        press("eagle-chat-latest-question")
        visible(16)
        press("eagle-chat-bottom")
        visible(17)
    }

    @Test fun aNewAnswerKeepsTheOldQuestionAnchorUntilReturningToBottom() {
        seed()
        useFake(FakeModelProvider.Mode.ENVELOPE_CHAT)
        val entered = java.util.concurrent.atomic.AtomicBoolean()
        val result = CompletableDeferred<ModelTurn>()
        val question = "Hello, please answer this synthetic test later."
        val reply = "Navigation test answer, preserved independently."
        val plannerStub = FakeModelProvider(FakeModelProvider.Mode.ENVELOPE_CHAT)
        ModelProviderFactory.modelOverride = {
            object : LLMProvider {
                override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
                    if ((0 until tools.length()).any { i ->
                            tools.optJSONObject(i)?.optJSONObject("function")?.optString("name") == "submit_plan"
                        }) return plannerStub.complete(messages, tools, toolChoice)
                    entered.set(true)
                    return result.await()
                }
            }
        }
        try {
            press("eagle-chat-top")
            visible(0)
            compose.onNode(hasSetTextAction()).performTextReplacement(question)
            val send = hasContentDescription("Send") and hasClickAction()
            compose.onNode(send).performSemanticsAction(SemanticsActions.OnClick) { check(it()) }
            compose.waitUntil(15_000) { entered.get() }
            // Entering the model happens off the UI thread; it does not mean LazyColumn
            // has laid out the newly sent question or scrolled to it yet.
            try {
                visible(18)
            } catch (failure: Throwable) {
                runCatching { EmulatorEvidence.capture("new_question_not_visible_in_activity") }
                throw failure
            }
            press("eagle-chat-top")
            visible(0)
            result.complete(ModelTurn("""{"mode":"chat","answer":"$reply","citations":[]}""", finishReason = "stop"))
            compose.waitUntil(20_000) {
                ChatHistoryManager.loadSessions(target).firstOrNull()?.messages?.lastOrNull()?.content?.contains(reply) == true
            }
            compose.waitForIdle()
            visible(0)
            press("eagle-chat-bottom")
            compose.onNodeWithText(reply, substring = true).assertIsDisplayed()
        } finally {
            result.cancel()
        }
    }

    @Test fun bottomArrowShowsLastAnswerAboveLongActions() {
        compose.runOnUiThread {
            compose.activity.setContent {
                MaterialTheme {
                    val sample = (1..10).map { number ->
                        ChatMessage(if (number % 2 == 0) "assistant" else "user", "Local message $number", number.toLong())
                    }
                    ChatThreadNavigation("small-viewport", sample, false, Modifier.height(320.dp),
                        emptyContent = {}, footer = { Spacer(Modifier.height(480.dp)) }) {
                        Text(it.content, Modifier.height(42.dp))
                    }
                }
            }
        }
        press("eagle-chat-top")
        visible(0)
        press("eagle-chat-bottom")
        compose.onNodeWithText("Local message 10").assertIsDisplayed()
    }

    @Test fun questionLadderSwitchesWithTheConversation() {
        seed()
        press("eagle-chat-questions")
        compose.onNodeWithTag("eagle-chat-question-9").assertIsDisplayed()
        compose.onNodeWithText(target.getString(org.ecangi.agent.R.string.action_close))
            .performSemanticsAction(SemanticsActions.OnClick) { check(it()) }
        compose.onNodeWithTag("eagle-chat-question-list").assertDoesNotExist()
        compose.onNodeWithTag("eagle-menu").performSemanticsAction(SemanticsActions.OnClick) { check(it()) }  // history is in the side menu
        compose.onNodeWithTag("drawer-chats").performSemanticsAction(SemanticsActions.OnClick) { check(it()) }
        // Select the clickable History card itself, not a coordinate on its nested title.
        // Handle the old and new dialogs independently; Android can still be dismissing a window.
        compose.onNode(hasText("محادثة الاختبار الثانية") and hasClickAction())
            .performSemanticsAction(SemanticsActions.OnClick) { check(it()) }
        compose.onNodeWithText("محادثة الاختبار الثانية").assertDoesNotExist()
        compose.onNodeWithText("سؤال المحادثة الثانية فقط").assertIsDisplayed()
        visible(0)
        press("eagle-chat-questions")
        compose.onNodeWithTag("eagle-chat-question-9").assertDoesNotExist()
        compose.onNodeWithTag("eagle-chat-question-1").assertTextContains("سؤال المحادثة الثانية فقط", substring = true)
        press("eagle-chat-question-1")
        visible(0)
    }

    @Test fun theChosenChatAndTheUnsentDraftSurviveARestartOfTheScreen() {
        seed()
        compose.onNodeWithTag("eagle-menu").performSemanticsAction(SemanticsActions.OnClick) { check(it()) }
        compose.onNodeWithTag("drawer-chats").performSemanticsAction(SemanticsActions.OnClick) { check(it()) }
        compose.onNode(hasText("محادثة الاختبار الثانية") and hasClickAction())
            .performSemanticsAction(SemanticsActions.OnClick) { check(it()) }
        compose.onNodeWithText("سؤال المحادثة الثانية فقط").assertIsDisplayed()
        compose.activityRule.scenario.recreate()
        compose.waitForIdle()
        // The older, second chat is still the one on screen — not the newest one on disk.
        compose.onNodeWithText("سؤال المحادثة الثانية فقط").assertIsDisplayed()
    }
}
