package org.ecangi.agent.e2e

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.ecangi.agent.R
import org.ecangi.agent.cleanv2.ChatHistoryManager
import org.ecangi.agent.cleanv2.ChatSession
import org.ecangi.agent.cleanv2.CleanChatActivity
import org.ecangi.agent.cleanv2.components.ChatMessage
import org.ecangi.agent.iaaa.*
import org.ecangi.agent.iaaa.deepmemory.DeepMemory
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/** Real chat UI; only provider and public-page reader are injected by the test. */
@RunWith(AndroidJUnit4::class)
class DeviceChatContractsTest : InstrumentationBase() {
    @get:Rule(order = 2) val compose = createAndroidComposeRule<CleanChatActivity>()
    private val app get() = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext

    private fun envelope(answer: String, mode: String = "chat") = ModelTurn(
        JSONObject().put("mode", mode).put("answer", answer).put("citations", JSONArray())
            .put("claimed_actions", JSONArray()).toString(), finishReason = "stop")

    private fun inject(provider: LLMProvider) {
        useFake(FakeModelProvider.Mode.ENVELOPE_CHAT)
        ModelProviderFactory.modelOverride = { provider }
    }

    private fun awaitText(text: String) = compose.waitUntil(45_000L) {
        compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
    }

    private fun send(question: String) {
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
    }

    private fun seed(messages: List<ChatMessage>) {
        assertTrue(ChatHistoryManager.saveSessions(app, listOf(ChatSession("device-contract", "Fixture", messages, System.currentTimeMillis()))))
        compose.activityRule.scenario.recreate()
    }

    @Test fun emptyProviderResponseShowsErrorAndExplicitRetryThenOneAnswer() {
        val question = "Please answer this fixture"
        inject(object : LLMProvider {
            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String) =
                ModelTurn(null, finishReason = "stop")
        })
        send(question)
        awaitText("The AI service returned no answer")
        compose.onNodeWithText("Retry").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(app.getString(R.string.chat_thinking)).assertDoesNotExist()
        useFake(FakeModelProvider.Mode.ENVELOPE_CHAT)
        compose.onNodeWithText("Retry").performClick()
        awaitText("Hello! I can search the web")
        compose.waitUntil(45_000L) {
            ChatHistoryManager.loadSessions(app).any { it.messages.lastOrNull()?.role == "assistant" }
        }
        val messages = ChatHistoryManager.loadSessions(app).single().messages
        assertEquals(1, messages.count { it.role == "user" && it.content == question })
        assertEquals(1, messages.count { it.role == "assistant" })
    }

    @Test fun indicatorRemainsVisibleWhenTheOwnerScrollsAwayAndStopEndsTheTurn() {
        useFake(FakeModelProvider.Mode.WAIT_FOR_STOP)
        seed((1..8).flatMap { n -> listOf(ChatMessage("user", "Old fixture question $n", n * 2L),
            ChatMessage("assistant", ("Old fixture answer $n. ").repeat(25), n * 2L + 1)) })
        send("Please keep this test request pending")
        val thinking = app.getString(R.string.chat_thinking)
        awaitText(thinking)
        compose.onNodeWithTag("eagle-chat-top").performClick()
        compose.onNodeWithText(thinking).assertIsDisplayed()
        compose.onNodeWithContentDescription("Stop response").performClick()
        awaitText("Request stopped")
        compose.onNodeWithText(thinking).assertDoesNotExist()
        compose.onNodeWithTag("eagle-chat-bottom").performClick()
        compose.onNodeWithText("Retry").performScrollTo().assertIsDisplayed()
    }

    @Test fun researchWithoutReadingIsCorrectedForTheLatestMessageNotTheOldTopic() {
        val old = "Research the old fixture topic"
        val latest = "Please say hello"
        val correction = AtomicBoolean(false)
        val requestOrder = AtomicReference<List<String>>(emptyList())
        inject(object : LLMProvider {
            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
                val rows = (0 until messages.length()).mapNotNull { messages.optJSONObject(it) }
                val last = rows.lastOrNull()?.optString("content").orEmpty()
                if (last == latest) {
                    requestOrder.set(rows.filter { it.optString("role") == "user" }.map { it.optString("content") })
                    return envelope("Stale research fixture must not appear", "research")
                }
                if (last.contains("nothing was read in this request")) {
                    correction.set(last.contains("LAST message") && last.contains("Never research an earlier topic"))
                }
                return envelope("Hello from the latest fixture")
            }
        })
        seed(listOf(ChatMessage("user", old, 1), ChatMessage("assistant", "Earlier fixture answer", 2)))
        send(latest)
        awaitText("Hello from the latest fixture")
        assertEquals(listOf(old, latest), requestOrder.get())
        assertTrue("The actual correction must address the latest message", correction.get())
        compose.onNodeWithText("Stale research fixture must not appear", substring = true).assertDoesNotExist()
    }

    @Test fun temporaryChatCannotKeepNotesLessonsFactsOrHistoryEvenIfModelRequestsWrites() {
        val memory = MemoryProvider.getOrInit { File(app.filesDir, "sovereign_memory.json") }
        val before = kotlinx.coroutines.runBlocking { memory.recallAll() }
        val facts = DeepMemory.facts(app).toJson().toString()
        val summaries = DeepMemory.summaries(app).toJson().toString()
        val definitions = AtomicReference<Set<String>>(emptySet())
        val refused = AtomicBoolean(false)
        val oldEnabled = DeepMemory.enabled
        val question = "Private fixture only"
        try {
            inject(object : LLMProvider {
                override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
                    val rows = (0 until messages.length()).mapNotNull { messages.optJSONObject(it) }
                    val receipts = rows.filter { it.optString("role") == "tool" }
                    if (rows.lastOrNull()?.optString("content") == question && receipts.isEmpty()) {
                        definitions.set((0 until tools.length()).mapNotNull {
                            tools.optJSONObject(it)?.optJSONObject("function")?.optString("name")
                        }.toSet())
                        return ModelTurn(null, listOf(
                            NativeToolCall("private-note", "remember", JSONObject().put("key", "private fixture").put("value", "Synthetic note").toString()),
                            NativeToolCall("private-lesson", "learn_lesson", JSONObject().put("lesson", "Use synthetic private rule")
                                .put("scope", "standing").put("basis", "stated").toString())
                        ), finishReason = "tool_calls")
                    }
                    if (receipts.size == 2) refused.set(receipts.all { !JSONObject(it.getString("content")).getBoolean("success") })
                    return envelope("Private fixture acknowledged")
                }
            })
            DeepMemory.enabled = { true } // Exercise real local-memory guards, not the fake-provider default.
            compose.onNodeWithTag("eagle-menu").performClick()
            compose.onNodeWithTag("drawer-temporary").performClick()
            awaitText("Temporary chat: not saved, not remembered")
            send(question)
            awaitText("Execution failed.")
            compose.onNodeWithText("Private fixture acknowledged", substring = true).assertDoesNotExist()
            assertTrue(definitions.get().isNotEmpty())
            assertTrue(setOf("remember", "learn_lesson", "recall", "connect_dots").none { it in definitions.get() })
            assertTrue("Both attempted writes must have failed in the native runtime", refused.get())
            assertEquals(before, kotlinx.coroutines.runBlocking { memory.recallAll() })
            assertEquals(facts, DeepMemory.facts(app).toJson().toString())
            assertEquals(summaries, DeepMemory.summaries(app).toJson().toString())
            assertTrue(ChatHistoryManager.loadSessions(app).isEmpty())
            compose.activityRule.scenario.recreate()
            compose.onNodeWithText(question).assertDoesNotExist()
            assertTrue(ChatHistoryManager.loadSessions(app).isEmpty())
        } finally {
            DeepMemory.enabled = oldEnabled
        }
    }
}
