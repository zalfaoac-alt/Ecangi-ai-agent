package org.ecangi.agent.e2e

import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CompletableDeferred
import org.ecangi.agent.R
import org.ecangi.agent.cleanv2.ChatHistoryManager
import org.ecangi.agent.cleanv2.ChatThreadNavigation
import org.ecangi.agent.cleanv2.CleanChatActivity
import org.ecangi.agent.cleanv2.components.ChatMessage
import org.ecangi.agent.cleanv2.components.turnActivity
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelProviderFactory
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.live.LiveExecutionJournal
import org.ecangi.agent.iaaa.stream.ReplyStream
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.IOException
import java.util.concurrent.atomic.AtomicReference

/** STR: the answer while it is being written, on a real screen. The model is scripted; nothing is sent. */
@RunWith(AndroidJUnit4::class)
class StreamingAnswerAcceptanceTest : InstrumentationBase() {
    @get:Rule(order = 2) val compose = createAndroidComposeRule<CleanChatActivity>()
    private val app get() = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
    private val half = "The first half of the answer"

    /** Writes [half] as a service does while it streams, then waits for [end]. */
    private fun writesHalf(end: CompletableDeferred<ModelTurn>, stream: AtomicReference<ReplyStream> = AtomicReference()) {
        useFake(FakeModelProvider.Mode.ENVELOPE_CHAT)
        val other = FakeModelProvider(FakeModelProvider.Mode.ENVELOPE_CHAT)
        ModelProviderFactory.modelOverride = {
            object : LLMProvider {
                override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
                    val live = ReplyStream.activeIn(kotlin.coroutines.coroutineContext)
                        ?: return other.complete(messages, tools, toolChoice)
                    stream.set(live)
                    live.reset()
                    live.flush("{\"mode\":\"chat\",\"answer\":\"$half")
                    return end.await()
                }
            }
        }
    }

    private fun ask(question: String) {
        // A real touch, as he sends it: first the button has to rest, then it is pressed where it stands.
        compose.onNode(hasSetTextAction()).performTextInput(question)
        val send = compose.onNodeWithContentDescription("Send")
        var last: androidx.compose.ui.geometry.Rect? = null
        var still = System.nanoTime()
        compose.waitUntil(10_000L) {
            val now = send.fetchSemanticsNode().boundsInRoot
            if (now != last) { last = now; still = System.nanoTime() }
            System.nanoTime() - still > 600_000_000L
        }
        send.assertIsDisplayed().assertIsEnabled().performClick()
        compose.waitUntil(45_000) { compose.onAllNodesWithText(half).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun savedAnswer(): ChatMessage? =
        ChatHistoryManager.loadSessions(app).firstOrNull()?.messages?.lastOrNull()?.takeIf { it.role == "assistant" }

    /** STR-01, STR-02, STR-08: shown while it is written, said so, and replaced by one answer, never doubled. */
    @Test fun theDraftIsShownWhileItIsWrittenAndOnlyTheAnswerRemains() {
        val end = CompletableDeferred<ModelTurn>()
        writesHalf(end)
        ask("Please stream this")
        compose.onNodeWithTag("eagle-turn-activity").assertIsDisplayed()
        compose.onNodeWithText("Writing the answer…").assertIsDisplayed()
        end.complete(ModelTurn("{\"mode\":\"chat\",\"answer\":\"$half and the second.\",\"citations\":[]}", finishReason = "stop"))
        compose.waitUntil(45_000) { savedAnswer() != null }
        compose.waitUntil(20_000) { compose.onAllNodesWithText("$half and the second.").fetchSemanticsNodes().size == 1 }
        compose.onNodeWithText(half).assertDoesNotExist()
        compose.onNodeWithTag("eagle-live-draft").assertDoesNotExist()
        compose.waitUntil(20_000) { compose.onAllNodesWithText(app.getString(R.string.chat_thinking)).fetchSemanticsNodes().isEmpty() }
        assertEquals(null, savedAnswer()?.unverifiedLabel)
    }

    /** STR-04, 05, 07, 09, 14: Stop keeps what was written, marks it as unfinished, and late text never appears. */
    @Test fun stopKeepsTheWrittenPartMarkedAsUnfinishedAndLateTextIsDropped() {
        val end = CompletableDeferred<ModelTurn>()
        val stream = AtomicReference<ReplyStream>()
        writesHalf(end, stream)
        ask("Please stream this and I will stop it")
        compose.onNodeWithContentDescription("Stop response").performClick()
        compose.waitUntil(45_000) { savedAnswer() != null }
        stream.get().flush("{\"mode\":\"chat\",\"answer\":\"$half and a late rest")
        compose.waitForIdle()
        compose.onAllNodesWithText("and a late rest", substring = true).fetchSemanticsNodes().let { assertTrue(it.isEmpty()) }
        assertEquals(half, savedAnswer()?.content)
        compose.onNodeWithText("The answer stopped here, unfinished and unchecked.").assertExists()
        end.cancel()
    }

    /** STR-07, 13, 14: the connection breaks for good after half the answer; the half stays, marked, with a retry. */
    @Test fun aBrokenConnectionKeepsTheWrittenPartAndOffersRetry() {
        val end = CompletableDeferred<ModelTurn>()
        writesHalf(end)
        ask("Please stream this until it breaks")
        end.completeExceptionally(IOException("HTTP 402"))
        compose.waitUntil(60_000) { savedAnswer() != null }
        assertEquals(half, savedAnswer()?.content)
        assertEquals("The answer stopped here, unfinished and unchecked.", savedAnswer()?.unverifiedLabel)
        compose.waitUntil(20_000) { compose.onAllNodesWithText("Retry").fetchSemanticsNodes().isNotEmpty() }
    }

    private var draft by mutableStateOf<String?>(null)
    private var messages by mutableStateOf((1..12).map { ChatMessage(if (it % 2 == 0) "assistant" else "user", "Row $it", it.toLong()) } +
        ChatMessage("user", "The question", 13L))

    private fun growingThread() {
        compose.runOnUiThread {
            compose.activity.setContent { MaterialTheme {
                ChatThreadNavigation("growing", messages, draft != null, Modifier.height(360.dp), emptyContent = {},
                    footer = { Spacer(Modifier.height(4.dp)) }, draft = draft) {
                    if (it.content.startsWith("Row")) Text(it.content, Modifier.height(60.dp))
                    else org.ecangi.agent.cleanv2.components.liveDraft(it.content)
                }
            } }
        }
        compose.waitForIdle()
    }

    private fun lines(count: Int) = (1..count).joinToString("\n\n") { "Line $it" }

    /** STR-10, STR-12: at the end of the chat he sees the newest line; the bottom arrow brings him back to it. */
    @Test fun theGrowingAnswerIsFollowedOnlyAtTheEndOfTheChat() {
        growingThread()
        for (count in listOf(3, 20, 40)) {
            compose.runOnUiThread { draft = lines(count) }
            compose.waitUntil(8_000) { compose.onNodeWithText("Line $count").isDisplayed() }
        }
        // STR-11: he pulls the page down to read; more text arrives and the page stays where he put it.
        compose.onNodeWithTag("eagle-chat-thread").performTouchInput { swipeDown() }
        compose.waitForIdle()
        val reading = (1..40).first { compose.onAllNodesWithText("Line $it").fetchSemanticsNodes().isNotEmpty() &&
            compose.onNodeWithText("Line $it").isDisplayed() }
        val at = compose.onNodeWithText("Line $reading").getUnclippedBoundsInRoot().top
        compose.runOnUiThread { draft = lines(80) }
        compose.waitForIdle()
        assertEquals(at.value, compose.onNodeWithText("Line $reading").getUnclippedBoundsInRoot().top.value, 1f)
        // The finished answer replaces the draft: still the same line in the same place.
        compose.runOnUiThread { messages = messages + ChatMessage("assistant", lines(80), 14L); draft = null }
        compose.waitForIdle()
        assertEquals(at.value, compose.onNodeWithText("Line $reading").getUnclippedBoundsInRoot().top.value, 1f)
        compose.onNodeWithTag("eagle-chat-bottom").performSemanticsAction(SemanticsActions.OnClick) { check(it()) }
        compose.waitUntil(8_000) { compose.onNodeWithText("Line 80").isDisplayed() }
    }

    /** STR-03, STR-15: the line names the tool that is running, and disappears with it. */
    @Test fun theStatusLineFollowsTheRunningToolAndNothingElse() {
        val journal = LiveExecutionJournal()
        compose.runOnUiThread { compose.activity.setContent { MaterialTheme { turnActivity(journal, writing = false) } } }
        compose.onNodeWithText(app.getString(R.string.chat_thinking)).assertIsDisplayed()
        compose.onNodeWithTag("eagle-turn-activity").assertDoesNotExist()
        journal.started("1", "web_search")
        compose.waitUntil(8_000) { compose.onAllNodesWithText("Searching the web…").fetchSemanticsNodes().isNotEmpty() }
        journal.finished("1", "web_search", true, "{}")
        compose.waitForIdle()
        compose.onNodeWithTag("eagle-turn-activity").assertDoesNotExist()
        compose.onNodeWithText(app.getString(R.string.chat_thinking)).assertIsDisplayed()
    }
}
