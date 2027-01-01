package org.ecangi.agent.e2e

import android.net.ConnectivityManager
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.semantics.SemanticsActions
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.ecangi.agent.cleanv2.ChatHistoryManager
import org.ecangi.agent.cleanv2.components.ChatMessage
import org.ecangi.agent.cleanv2.ChatSession
import org.ecangi.agent.cleanv2.CleanChatActivity
import org.ecangi.agent.cleanv2.tr
import org.ecangi.agent.iaaa.DeepSeekNativeProvider
import org.ecangi.agent.iaaa.ModelProviderFactory
import org.ecangi.agent.iaaa.deepmemory.DeepMemory
import org.ecangi.agent.iaaa.deepmemory.FactStore
import org.ecangi.agent.iaaa.documents.DocumentsModule
import org.ecangi.agent.iaaa.schedule.ScheduledWorker
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.time.LocalDateTime

/** REL-08, 09, 10: the phone's own network is switched off; what needs no network works, the rest says so. */
@RunWith(AndroidJUnit4::class)
class OfflineDeviceTest : InstrumentationBase() {
    @get:Rule(order = 2) val compose = createAndroidComposeRule<CleanChatActivity>()
    private val app get() = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
    private val network get() = app.getSystemService(ConnectivityManager::class.java)
    private val made = ArrayList<File>()

    private fun shell(command: String) = ParcelFileDescriptor.AutoCloseInputStream(
        InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command)).use { it.readBytes() }

    private fun until(what: String, done: () -> Boolean) {
        val end = SystemClock.elapsedRealtime() + 40_000
        while (!done()) {
            assertTrue(what, SystemClock.elapsedRealtime() < end)
            SystemClock.sleep(250)
        }
    }

    @Before fun leaveTheNetwork() {
        assumeTrue("the Android 8 emulator has a cable that no command unplugs", Build.VERSION.SDK_INT >= 29)
        shell("svc wifi disable"); shell("svc data disable")
        until("the network did not go off") { network.activeNetwork == null }
    }

    @After fun returnToTheNetwork() {
        if (Build.VERSION.SDK_INT < 29) return
        made.forEach { it.delete() }
        connect()
    }

    /** A switch-on that arrives while Android is still switching off is dropped, so it is said again until it is heard. */
    private fun connect() {
        var asked = 0L
        until("the network did not come back") {
            if (network.activeNetwork == null && SystemClock.elapsedRealtime() - asked > 5_000) {
                shell("svc data enable"); shell("svc wifi enable")
                asked = SystemClock.elapsedRealtime()
            }
            network.activeNetwork != null
        }
    }

    private fun SemanticsNodeInteraction.press() = performSemanticsAction(SemanticsActions.OnClick) { check(it()) }
    private fun shown(text: String) = compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

    @Test fun oldChatsOpenAndAreSearchedWithoutANetwork() {
        assertTrue(ChatHistoryManager.saveSessions(app, listOf(
            ChatSession("a", "Harbour notes", listOf(ChatMessage("user", "When does it close?", 1),
                ChatMessage("assistant", "The lighthouse closes at sunset", 2)), 2),
            ChatSession("b", "Shopping", listOf(ChatMessage("user", "Buy bread", 3), ChatMessage("assistant", "Noted", 4)), 4))))
        compose.activityRule.scenario.recreate()
        compose.waitUntil(20_000) { compose.onAllNodesWithTag("eagle-menu").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("eagle-menu").press()
        compose.onNodeWithTag("drawer-chats").press()
        compose.onNode(hasSetTextAction() and hasText(tr("ابحث في المحادثات"))).performTextReplacement("lighthouse")
        compose.onNode(hasText("Harbour notes") and hasClickAction()).press()
        compose.waitUntil(20_000) { shown("The lighthouse closes at sunset") }
    }

    @Test fun memoryRemindersAndFilesWorkWithoutANetwork() {
        val facts = DeepMemory.facts(app)
        val fact = requireNotNull(facts.add("The spare key is with the neighbour, note ${System.nanoTime() % 10_000}", FactStore.Kind.entries.first()))
        assertEquals(fact.text, DeepMemory.facts(app).get(fact.id)?.text)
        assertTrue(facts.trash(fact.id))

        val store = ScheduledWorker.store(app)
        val later = LocalDateTime.now().plusDays(2).withSecond(0).withNano(0)
        val reminder = store.add(false, later.toString(), "EAGLE-OFFLINE reminder")
        ScheduledWorker.plan(app, reminder)
        assertNotNull(ScheduledWorker.nextRun(requireNotNull(store.get(reminder.id)), LocalDateTime.now()))
        ScheduledWorker.plan(app, requireNotNull(store.update(reminder.id) { it.copy(enabled = false) }))

        val tool = DocumentsModule(app).tools.single { it.definition.name == DocumentsModule.TOOL }
        listOf("pdf", "docx", "xlsx").forEach { format ->
            val table = JSONObject().put("header", JSONArray(listOf("Item", "Sum")))
                .put("rows", JSONArray().put(JSONArray(listOf("Bread", 3))))
            // A workbook is the table itself; the other two are blocks of text and tables.
            val content = if (format == "xlsx") table else JSONObject().put("blocks", JSONArray()
                .put(JSONObject().put("type", "paragraph").put("text", "Made without a network")).put(table.put("type", "table")))
            val receipt = JSONObject(runBlocking { tool.execute(JSONObject().put("format", format)
                .put("title", "EAGLE-OFFLINE-${System.nanoTime() % 100_000}").put("content", content)) })
            assertTrue("$format: $receipt", receipt.optBoolean("saved"))
            made += File(app.filesDir, "documents/" + receipt.getString("file")).also { assertTrue(it.length() > 0) }
        }
    }

    /** The real client of the model against a network that is off: said plainly, kept, and sent when it is back. */
    @Test fun aMessageWithoutANetworkIsKeptAndSentWhenItReturns() {
        useFake(FakeModelProvider.Mode.PLAIN_PROSE)
        val back = FakeModelProvider(FakeModelProvider.Mode.PLAIN_PROSE)
        ModelProviderFactory.modelOverride = {
            if (network.activeNetwork == null) DeepSeekNativeProvider({ "offline-test" }) else back
        }
        val question = "What is left for the trip?"
        compose.onNode(hasSetTextAction()).performTextReplacement(question)
        compose.onNode(hasContentDescription("Send") and hasClickAction()).press()
        compose.waitUntil(60_000) { shown("Retry") }
        compose.onNodeWithText(question).assertIsDisplayed()
        assertTrue("an answer was invented", !shown("Hello there"))
        connect()
        compose.onNode(hasText("Retry") and hasClickAction()).press()
        compose.waitUntil(45_000) { shown("Hello there, how can I help you today?") }
        compose.waitUntil(20_000) { ChatHistoryManager.loadSessions(app).any { it.messages.size == 2 } }
        val kept = ChatHistoryManager.loadSessions(app).single { chat -> chat.messages.any { it.content == question } }
        assertEquals("sent twice", 1, kept.messages.count { it.content == question })
    }
}
