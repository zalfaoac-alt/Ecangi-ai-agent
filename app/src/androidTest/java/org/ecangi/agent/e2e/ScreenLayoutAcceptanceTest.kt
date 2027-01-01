package org.ecangi.agent.e2e

import android.content.pm.ActivityInfo
import android.content.res.Configuration
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.ecangi.agent.cleanv2.ChatThreadNavigation
import org.ecangi.agent.cleanv2.components.ChatMessage
import org.ecangi.agent.cleanv2.components.EagleVisualTheme
import org.ecangi.agent.cleanv2.components.WhyNot
import org.ecangi.agent.cleanv2.components.readable
import org.ecangi.agent.cleanv2.components.why
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** UI-08, 12, 16, 17: a small window, a wide one, a control that is off, a long chat. */
@RunWith(AndroidJUnit4::class)
class ScreenLayoutAcceptanceTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private var chat by mutableStateOf((0 until 300).map { ChatMessage(if (it % 2 == 0) "user" else "assistant", "row $it", 100L + it) })
    private var draft by mutableStateOf<String?>(null)
    private var busy by mutableStateOf(false)
    private var tall by mutableStateOf(600)
    private val drawn = HashSet<String>()

    private fun showChat() {
        compose.setContent { EagleVisualTheme { Box(Modifier.height(tall.dp)) {
            ChatThreadNavigation("s", chat, busy, draft = draft, emptyContent = {}, footer = {}) { drawn += it.content; Text(it.content) }
        } } }
        compose.waitUntil(8_000) { last() }
    }

    private fun last() = compose.onNodeWithTag("eagle-chat-message-299", useUnmergedTree = true).isDisplayed()

    @Test fun theLastMessageStaysInSightWhenTheKeyboardTakesHalfTheScreen() {
        showChat()
        tall = 260
        compose.waitForIdle()
        compose.waitUntil(8_000) { last() }
        EmulatorEvidence.capture("chat_keyboard_open")
    }

    /** A slow phone opens the keyboard after he has sent: what he asked, or the end of what is written, stays in sight. */
    @Test fun aLateKeyboardDoesNotCoverTheQuestionThatWaitsForItsAnswer() {
        fun question() = compose.onNodeWithTag("eagle-chat-message-300", useUnmergedTree = true).isDisplayed()
        fun lastWords() = compose.onNodeWithText("Paragraph 60").isDisplayed()
        showChat()
        compose.runOnUiThread { chat = chat + ChatMessage("user", "just asked", 900L); busy = true }
        compose.waitUntil(8_000) { question() }
        compose.runOnUiThread { tall = 260 }
        compose.waitForIdle()
        compose.waitUntil(8_000) { question() }
        compose.runOnUiThread { tall = 600; draft = (1..60).joinToString("\n\n") { "Paragraph $it" } }
        compose.waitUntil(8_000) { lastWords() }
        compose.runOnUiThread { tall = 260 }
        compose.waitForIdle()
        compose.waitUntil(8_000) { lastWords() }
    }

    @Test fun whoReadsOlderMessagesIsNotMovedByTheKeyboard() {
        showChat()
        compose.onNodeWithTag("eagle-chat-thread").performTouchInput { swipeDown() }
        compose.waitForIdle()
        tall = 260
        compose.waitForIdle()
        assertTrue("he stays where he was reading", !last())
    }

    @Test fun aLongChatDrawsOnlyWhatIsSeenAndFollowsTheFinger() {
        showChat()
        val first = drawn.size
        assertTrue("drawn: $first of ${chat.size}", first < chat.size / 3)
        compose.onNodeWithTag("eagle-chat-thread").performTouchInput { swipeDown() }
        compose.waitUntil(8_000) { !last() }
        compose.onNodeWithTag("eagle-chat-thread").performTouchInput { swipeUp() }
        compose.waitUntil(8_000) { last() }
    }

    @Test fun aWideScreenKeepsLinesReadable() {
        compose.setContent { EagleVisualTheme { Box(Modifier.requiredWidth(1200.dp)) { Box(Modifier.readable().testTag("column")) { Text("x") } } } }
        assertEquals(840f, compose.onNodeWithTag("column").getUnclippedBoundsInRoot().width.value, 1f)
    }

    @Test fun aControlThatIsOffSaysWhyToTheEyeAndToAReader() {
        var reason by mutableStateOf<String?>("Wait")
        var used = 0
        compose.setContent { EagleVisualTheme {
            TextButton({ used++ }, Modifier.testTag("off").why(reason), enabled = reason == null) { Text("Go") }
        } }
        val button = compose.onNodeWithTag("off")
        button.assertIsNotEnabled().assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Wait"))
        button.performTouchInput { down(center); up() }
        compose.waitForIdle()
        assertEquals("Wait", WhyNot.said)
        assertEquals(0, used)
        reason = null
        button.assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.StateDescription)).performClick()
        compose.waitForIdle()
        assertEquals(1, used)
    }
}

/** Turning the phone while Eagle answers must not close the screen, which would stop the answer. */
@RunWith(AndroidJUnit4::class)
class TurnedPhoneAcceptanceTest : InstrumentationBase() {
    @get:Rule(order = 2) val compose = createAndroidComposeRule<org.ecangi.agent.cleanv2.CleanChatActivity>()

    @Test fun theSameScreenGoesOnWhenThePhoneIsTurned() {
        val before = compose.activity
        try {
            compose.runOnUiThread { before.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE }
            compose.waitUntil(15_000) { before.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE }
            compose.waitForIdle()
            assertTrue("the same screen, not a new one", !before.isDestroyed && !before.isFinishing)
            compose.onNodeWithTag("eagle-menu").assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.TestTag))
            EmulatorEvidence.capture("chat_landscape")
        } finally {
            compose.runOnUiThread { before.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }
        }
    }
}
