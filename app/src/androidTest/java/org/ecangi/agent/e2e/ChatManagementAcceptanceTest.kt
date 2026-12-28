package org.ecangi.agent.e2e

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.ecangi.agent.cleanv2.ChatHistoryManager
import org.ecangi.agent.cleanv2.ChatSession
import org.ecangi.agent.cleanv2.CleanChatActivity
import org.ecangi.agent.cleanv2.components.ChatMessage
import org.ecangi.agent.cleanv2.components.HistoryText
import org.ecangi.agent.cleanv2.components.deletionWarning
import org.ecangi.agent.cleanv2.components.sharingNotice
import org.ecangi.agent.cleanv2.tr
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The chat list and the open chat, driven as he drives them, on the real screen and the real encrypted store. */
@RunWith(AndroidJUnit4::class)
class ChatManagementAcceptanceTest : InstrumentationBase() {
    @get:Rule(order = 2) val compose = createAndroidComposeRule<CleanChatActivity>()
    private val target get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val lang get() = org.ecangi.agent.cleanv2.AppLanguage.current(target)
    private fun stored() = ChatHistoryManager.loadSessions(target)
    private fun stored(id: String) = stored().single { it.id == id }

    private fun SemanticsNodeInteraction.press() = performSemanticsAction(SemanticsActions.OnClick) { check(it()) }
    private fun button(text: String) = compose.onNode(hasText(text) and hasClickAction())
    private fun card(title: String) = compose.onNode(hasText(title) and hasClickAction())
    private fun icon(name: String) = compose.onNode(hasContentDescription(name) and hasClickAction())
    private fun wait(until: () -> Boolean) = compose.waitUntil(20_000, until)
    /** What the screen holds when a wait fails: every text and button name on it, and what is saved. */
    private fun whatStands(): String {
        val nodes = compose.onAllNodes(SemanticsMatcher("anything") { true }).fetchSemanticsNodes()
        val words = nodes.flatMap { node ->
            node.config.getOrElse(SemanticsProperties.Text) { emptyList() }.map { it.text } +
                node.config.getOrElse(SemanticsProperties.ContentDescription) { emptyList() }
        }
        return "on screen $words, saved ${stored().map { chat -> chat.messages.map { it.role + ": " + it.content } }}"
    }
    private fun shown(text: String) = compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

    private fun chat(id: String, title: String, text: String, at: Long) = ChatSession(id, title,
        listOf(ChatMessage("user", text, at), ChatMessage("assistant", "Reply in $title", at + 1)), at + 1)

    private fun seed(vararg chats: ChatSession) {
        require(ChatHistoryManager.saveSessions(target, chats.toList()))
        compose.activityRule.scenario.recreate()
        compose.waitForIdle()
    }

    private fun openList() {
        compose.onNodeWithTag("eagle-menu").press()
        compose.onNodeWithTag("drawer-chats").press()
        compose.waitForIdle()
    }

    private fun send(text: String) {
        compose.onNode(hasSetTextAction()).performTextReplacement(text)
        icon("Send").press()
    }

    /** CHT-01, 02, 03: a new chat is empty, takes its name from the first message, and is stored without being asked. */
    @Test fun aNewChatIsNamedAndSavedByItself() {
        useFake(FakeModelProvider.Mode.ENVELOPE_CHAT)
        seed(chat("old", "Old chat", "An older question", 100))
        icon(tr("بدء محادثة جديدة")).press()
        compose.onNodeWithText("An older question").assertDoesNotExist()
        send("Compare the two apartments near the university campus for me")
        wait { stored().any { it.id != "old" && it.messages.size == 2 } }
        assertEquals("Compare the two apartments near the…", stored().single { it.id != "old" }.title)
        assertEquals("the older chat is untouched", 2, stored("old").messages.size)
    }

    /** CHT-04, 08, 09, 10: rename, pin, archive and take back out, each kept in the store. */
    @Test fun renamePinArchiveAndUnarchive() {
        seed(chat("one", "Only chat", "Some question", 100))
        openList()
        button(tr("إعادة تسمية")).press()
        compose.onNode(hasSetTextAction() and hasText("Only chat")).performTextReplacement("Trip plan")
        button(tr("حفظ")).press()
        wait { stored("one").title == "Trip plan" }
        button(HistoryText.pin(lang, false)).press()
        wait { stored("one").pinned }
        compose.onNodeWithText("📌 Trip plan").assertExists()
        button(HistoryText.archive(lang, false)).press()
        wait { stored("one").archived }
        compose.onNodeWithText(tr("لا توجد محادثات.")).assertIsDisplayed()
        button(HistoryText.archiveSwitch(lang, false)).press()
        button(HistoryText.archive(lang, true)).press()
        wait { !stored("one").archived }
        button(HistoryText.archiveSwitch(lang, true)).press()
        compose.onNodeWithText("Trip plan").assertExists()
        assertEquals("Trip plan", stored("one").title)
    }

    /** CHT-05, 06: one search reaches an archived chat, shows where it matches, and opens it at that place. */
    @Test fun theSearchFindsAnArchivedChatAndOpensItAtTheMatch() {
        val long = (1..14).flatMap { listOf(ChatMessage("user", "Question number $it", 100L + it * 2),
            ChatMessage("assistant", if (it == 3) "The lighthouse closes at sunset" else "Plain reply $it", 101L + it * 2)) }
        seed(chat("main", "Main chat", "Nothing special", 900),
            ChatSession("shelf", "Shelved", long, 200, archived = true))
        openList()
        compose.onNode(hasSetTextAction() and hasText(tr("ابحث في المحادثات"))).performTextReplacement("lighthouse")
        compose.onNodeWithTag("eagle-history-snippet", useUnmergedTree = true).assertTextContains("The lighthouse closes at sunset")
        compose.onNodeWithText("Main chat").assertDoesNotExist()
        card("Shelved").press()
        wait { compose.onAllNodesWithTag("eagle-chat-find").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("1/1").assertIsDisplayed()
        wait { shown("The lighthouse closes at sunset") }
        compose.onNodeWithTag("eagle-chat-message-5", useUnmergedTree = true).assertIsDisplayed()
    }

    /** CHT-07: the trash keeps a chat until he confirms; then it is gone, and an old screen cannot bring it back. */
    @Test fun aChatIsDeletedForGoodOnlyFromTheTrashAndAfterConfirming() {
        val gone = chat("gone", "Private matter", "A private question", 300)
        seed(chat("keep", "Kept chat", "A question to keep", 400), gone)
        openList()
        compose.onAllNodesWithText(tr("إلى السلة"))[1].press()
        wait { stored("gone").trashed }
        button(tr("السلة")).press()
        button(tr("حذف نهائي")).press()
        compose.onNodeWithText(deletionWarning(listOf(stored("gone")))).assertIsDisplayed()
        compose.onAllNodesWithText(tr("إلغاء")).fetchSemanticsNodes().let { assertEquals(1, it.size) }
        button(tr("إلغاء")).press()
        assertTrue("cancelling deletes nothing", stored("gone").trashed)
        button(tr("حذف نهائي")).press()
        compose.onNodeWithTag("eagle-chat-delete-confirm").press()
        wait { stored().none { it.id == "gone" } }
        wait { shown(tr("السلة فارغة.")) }
        assertTrue(ChatHistoryManager.saveSessions(target, listOf(gone.copy(updatedAt = 999))))
        assertEquals(listOf("keep"), stored().map { it.id })
        compose.activityRule.scenario.recreate()
        compose.waitForIdle()
        assertEquals(listOf("keep"), stored().map { it.id })
    }

    // Read exactly one persisted revision: the old four-message chat and the newly
    // edited, still-unanswered chat must never jointly satisfy readiness.
    private fun editedAnswerSaved(read: () -> ChatSession): Boolean {
        val snapshot = read()
        return snapshot.messages.size == 4 && snapshot.branches.isNotEmpty() &&
            snapshot.messages[2].role == "user" && snapshot.messages[2].content == "Second question" &&
            snapshot.messages[3].role == "assistant" && snapshot.messages[3].content.isNotBlank() &&
            snapshot.messages[3].unverifiedLabel == null
    }

    @Test fun editedAnswerReadinessCannotCombineTwoStoredRevisions() {
        val first = ChatMessage("user", "First question", 100)
        val reply = ChatMessage("assistant", "First reply", 101)
        val prior = ChatSession("e", "Edit", listOf(first, reply, ChatMessage("user", "Secnd question", 102),
            ChatMessage("assistant", "Second reply", 103)), 103)
        val pending = prior.copy(messages = listOf(first, reply, ChatMessage("user", "Second question", 104)),
            branches = listOf(org.ecangi.agent.cleanv2.ChatBranch(101, prior.messages.drop(2))), updatedAt = 104)
        val finished = pending.copy(messages = pending.messages + ChatMessage("assistant", "New reply", 105), updatedAt = 105)
        val oldReads = listOf(prior, pending).iterator()
        assertTrue("old predicate falsely accepted two incompatible snapshots",
            oldReads.next().messages.size == 4 && oldReads.next().branches.isNotEmpty())
        val reads = listOf(prior, pending, finished).iterator()
        assertFalse("old complete turn is not the edited turn", editedAnswerSaved { reads.next() })
        assertFalse("edited question alone is not a persisted answer", editedAnswerSaved { reads.next() })
        assertTrue("new complete edited turn is ready", editedAnswerSaved { reads.next() })
        assertFalse("a partial response cannot authorize recreation",
            editedAnswerSaved { finished.copy(messages = pending.messages + ChatMessage("assistant", "Partial", 105, unverifiedLabel = "unfinished")) })
        assertFalse("predicate must consume exactly one revision per invocation", reads.hasNext())
    }

    /** CHT-11, 12, 13: an edited question starts again from there; the old one stays a version, through a restart too. */
    @Test fun anEditedQuestionKeepsItsOldVersion() {
        val witnesses = mutableListOf<String>()
        fun capture(stage: String) {
            val state = stored("e")
            fun shape(messages: List<ChatMessage>) = messages.joinToString(",") {
                "${it.role}:${it.timestamp}:unfinished=${it.unverifiedLabel != null}"
            }
            witnesses += "$stage: updated=${state.updatedAt} live=${shape(state.messages)} branches=" +
                state.branches.joinToString(";") { "${it.after}:${shape(it.messages)}" }
        }
        useFake(FakeModelProvider.Mode.ENVELOPE_CHAT)
        seed(ChatSession("e", "Edit", listOf(ChatMessage("user", "First question", 100), ChatMessage("assistant", "First reply", 101),
            ChatMessage("user", "Secnd question", 102), ChatMessage("assistant", "Second reply", 103)), 103))
        val edits = compose.onAllNodesWithContentDescription(tr("تعديل وإعادة إرسال"))
        edits[edits.fetchSemanticsNodes().lastIndex].press()   // the last question; earlier ones may be off the screen
        compose.onNodeWithTag("eagle-editing").assertIsDisplayed()
        send("Second question")
        wait { editedAnswerSaved { stored("e") } }
        capture("edited-answer-persisted")
        val editedTail = stored("e").messages.drop(2)
        assertEquals(listOf("First question", "First reply", "Second question"), stored("e").messages.take(3).map { it.content })
        assertEquals(listOf("Secnd question", "Second reply"), stored("e").branches.single().messages.map { it.content })
        compose.onNodeWithTag("eagle-editing").assertDoesNotExist()
        compose.activityRule.scenario.recreate()
        compose.waitForIdle()
        capture("recreated")
        icon(tr("النسخة السابقة")).press()
        wait { shown("Secnd question") && shown("Second reply") }
        compose.onNodeWithText("Second question").assertDoesNotExist()
        wait { stored("e").messages.last().content == "Second reply" }
        capture("previous-selected")
        icon(tr("النسخة التالية")).press()
        wait { stored("e").messages[2].content == "Second question" }
        capture("next-selected")
        // "Answer again" keeps the first answer as a version of the answer.
        compose.onNodeWithTag("eagle-chat-bottom").press()
        // The chat moves to its end on Android's own main thread, which the test clock does not wait for.
        val again = hasContentDescription(tr("أجب من جديد")) and hasClickAction()
        runCatching { wait { compose.onAllNodes(again).fetchSemanticsNodes().size == 1 } }
            .onFailure {
                capture("again-missing")
                throw AssertionError("no single \"answer again\"; ${whatStands()}; EDIT_VERSION_WITNESS $witnesses", it)
            }
        assertEquals("the entire edited turn must survive both version switches", editedTail, stored("e").messages.drop(2))
        icon(tr("أجب من جديد")).press()
        wait { stored("e").messages.size == 5 }
        wait { compose.onAllNodesWithContentDescription(tr("الجواب السابق")).fetchSemanticsNodes().isNotEmpty() }
    }

    /** CHT-14, 15: he is told what goes out before anything does, and secrets are not in the copy. */
    @Test fun sharingSaysWhatGoesOutFirst() {
        val chat = ChatSession("s", "Bank", listOf(ChatMessage("user", "password: Hunter2xyz", 100, attachment = "contract.pdf"),
            ChatMessage("assistant", "Noted", 101)), 101)
        seed(chat)
        openList()
        button(tr("مشاركة")).press()
        compose.onNodeWithTag("eagle-share-notice").assertTextContains(sharingNotice(chat))
        compose.onNodeWithText(tr("اذكر أسماء الملفات")).assertIsDisplayed()
        button(tr("حفظ على الهاتف")).assertIsDisplayed()
        val file = org.ecangi.agent.cleanv2.ChatExport.write(target, stored("s"), withFileNames = false)
        try {
            val text = file.readText()
            assertTrue(text, text.contains("# Bank") && text.contains("Noted"))
            assertFalse(text, text.contains("Hunter2xyz") || text.contains("contract.pdf"))
        } finally { file.delete() }
    }

    /** CHT-18: a new chat is started inside a project and stays there. */
    @Test fun aNewChatInsideAProjectBelongsToIt() {
        useFake(FakeModelProvider.Mode.ENVELOPE_CHAT)
        seed(chat("v", "Villa budget", "How much is left?", 100).copy(project = "Villa"), chat("o", "Other", "Hello", 90))
        openList()
        button("📁 Villa").press()
        compose.onNodeWithText("Other").assertDoesNotExist()
        button(tr("محادثة جديدة في هذا المشروع")).press()
        compose.onNodeWithTag("eagle-chat-project").assertTextContains("Villa", substring = true)
        send("Which tiles did we choose?")
        wait { stored().any { it.title.startsWith("Which tiles") && it.messages.size == 2 } }
        assertEquals("Villa", stored().single { it.title.startsWith("Which tiles") }.project)
    }

    /** CHT-17, 19: each chat keeps its own unsent words while he moves between chats. */
    @Test fun unsentWordsStayWithTheirChat() {
        seed(chat("a", "Chat A", "Question A", 200), chat("b", "Chat B", "Question B", 100))
        compose.onNode(hasSetTextAction()).performTextReplacement("half a thought")
        openList(); card("Chat B").press()
        compose.onNodeWithText("Question B").assertIsDisplayed()
        compose.onNodeWithText("half a thought").assertDoesNotExist()
        openList(); card("Chat A").press()
        compose.onNodeWithText("half a thought").assertIsDisplayed()
        compose.onNodeWithText("Question A").assertIsDisplayed()
    }
}
