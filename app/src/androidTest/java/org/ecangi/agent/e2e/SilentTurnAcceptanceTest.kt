package org.ecangi.agent.e2e

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.ecangi.agent.R
import org.ecangi.agent.cleanv2.ChatHistoryManager
import org.ecangi.agent.cleanv2.CleanChatActivity
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Reproduces an interrupted, persisted send without making any real provider calls. */
@RunWith(AndroidJUnit4::class)
class SilentTurnAcceptanceTest : InstrumentationBase() {
    @get:Rule(order = 2) val compose = createAndroidComposeRule<CleanChatActivity>()

    @Test fun interruptedPersistedTurnMustOfferRetryAfterRecreation() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
        val question = "Please hold this request"
        useFake(FakeModelProvider.Mode.WAIT_FOR_STOP)
        compose.onNodeWithText("Message Eagle...").performTextInput(question)
        compose.onNodeWithContentDescription("Send").performClick()
        val thinking = app.getString(R.string.chat_thinking)
        compose.waitUntil(45_000L) {
            compose.onAllNodesWithText(thinking).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText(thinking).assertIsDisplayed()
        compose.waitUntil(45_000L) {
            ChatHistoryManager.loadSessions(app).any { session ->
                session.messages.lastOrNull()?.let { it.role == "user" && it.content == question } == true
            }
        }
        compose.activityRule.scenario.recreate()
        // Recreating the screen cancels the old coroutine; the user message is durable.
        // The owner must see an explicit retry, not an unanswered bubble in an idle screen.
        compose.onNodeWithText(question).assertIsDisplayed()
        compose.onNodeWithText("Retry").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Request interrupted").assertIsDisplayed()
        compose.onNodeWithText(thinking).assertDoesNotExist()
        useFake(FakeModelProvider.Mode.ENVELOPE_CHAT)
        compose.onNodeWithText("Retry").performClick()
        compose.waitUntil(45_000L) {
            compose.onAllNodesWithText("Hello! I can search the web", substring = true)
                .fetchSemanticsNodes().isNotEmpty()
        }
        org.junit.Assert.assertEquals(1, ChatHistoryManager.loadSessions(app)
            .flatMap { it.messages }.count { it.role == "user" && it.content == question })
    }
}
