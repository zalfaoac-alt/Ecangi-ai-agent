package org.ecangi.agent.e2e

import android.app.NotificationManager
import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.ListenableWorker
import androidx.work.testing.TestListenableWorkerBuilder
import kotlinx.coroutines.runBlocking
import org.ecangi.agent.cleanv2.ChatHistoryManager
import org.ecangi.agent.cleanv2.components.ChatMessage
import org.ecangi.agent.cleanv2.ChatSession
import org.ecangi.agent.cleanv2.CleanChatActivity
import org.ecangi.agent.iaaa.notice.NoticeLedger
import org.ecangi.agent.iaaa.notice.NoticeState
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelProviderFactory
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.modules.ModuleRegistry
import org.ecangi.agent.iaaa.promises.CommitmentChannel
import org.ecangi.agent.iaaa.promises.CommitmentModule
import org.ecangi.agent.iaaa.promises.CommitmentPace
import org.ecangi.agent.iaaa.promises.CommitmentSettings
import org.ecangi.agent.iaaa.promises.CommitmentSource
import org.ecangi.agent.iaaa.promises.CommitmentState
import org.ecangi.agent.iaaa.promises.CommitmentStateStore
import org.ecangi.agent.iaaa.promises.CommitmentWorker
import org.ecangi.agent.iaaa.promises.PromiseRecord
import org.ecangi.agent.iaaa.promises.PromiseStore
import org.ecangi.agent.iaaa.promises.SourceOutcome
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.ecangi.agent.iaaa.spend.SpendMeter
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

/** The automatic follow-up on real Android: the worker, storage, notification and screens of the app itself. */
@RunWith(AndroidJUnit4::class)
class CommitmentAcceptanceTest : InstrumentationBase() {
    @get:Rule(order = 2) val compose = createAndroidComposeRule<CleanChatActivity>()
    private val app: Context = ApplicationProvider.getApplicationContext()
    private val states get() = CommitmentStateStore(app.filesDir)
    private val token = UUID.randomUUID().toString().filter(Char::isLetter)

    /** Reads commitments out of the data it is given, as a model would; never calls a remote service. */
    private inner class Reader : LLMProvider {
        override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
            val prompt = messages.getJSONObject(0).getString("content")
            val source = Regex("\"sourceId\":\"(chat-[0-9]+)\"").find(prompt.substringAfter("DATA (JSON):"))
            val found = JSONArray()
            if (source != null && token in prompt) found.put(JSONObject().put("sourceId", source.groupValues[1])
                .put("side", "OWED_BY_OWNER").put("party", "Karim").put("quote", sentence).put("certainty", "clear"))
            return ModelTurn(JSONObject().put("commitments", found).put("changes", JSONArray())
                .put("details", JSONArray()).toString(), finishReason = "stop")
        }
    }

    private val sentence get() = "I promised Karim the $token plan tomorrow."

    /** The register exactly as other tests left it: this test's own records must not change what they see. */
    private val registerFiles = listOf("promises.json", "promises.json.prev").map { File(app.filesDir, it) }
    private lateinit var registerBefore: List<ByteArray?>

    @Before fun allow() {
        registerBefore = registerFiles.map { if (it.exists()) it.readBytes() else null }
        ModuleRegistry.forApp(app).setEnabled(CommitmentModule.ID, true, confirmed = true)
        states.change { CommitmentState(CommitmentSettings(sources = setOf(CommitmentSource.CHATS))) }
        ModelProviderFactory.modelOverride = { Reader() }
        SpendMeter.Store(app).setBudget(SpendMeter.DEEPSEEK, 5.0)
    }

    @After fun restore() {
        ScreenPolicy.resume(byOwner = true)
        states.change { CommitmentState() }
        SpendMeter.Store(app).setBudget(SpendMeter.DEEPSEEK, null)
        registerFiles.zip(registerBefore).forEach { (file, bytes) ->
            if (bytes == null) file.delete() else file.writeBytes(bytes)
        }
    }

    private fun writeInChat() {
        val now = System.currentTimeMillis()
        ChatHistoryManager.saveSessions(app, listOf(ChatSession(UUID.randomUUID().toString(), "Plans",
            listOf(ChatMessage("user", sentence, now - 1)), now)))
    }

    private fun wake() = runBlocking { TestListenableWorkerBuilder<CommitmentWorker>(app).build().doWork() }
    private fun found(): List<PromiseRecord> =
        PromiseStore(app.filesDir).load().filter { it.evidenceQuote == sentence }

    @Test fun androidWakesItAndTheOwnerIsRemindedWithoutAsking() {
        writeInChat()
        assertEquals(ListenableWorker.Result.success(), wake())
        val record = found().single()
        assertEquals(CommitmentChannel.CHAT, record.track?.origin?.channel)
        assertEquals("Plans", record.track?.origin?.label)
        val manager = app.getSystemService(NotificationManager::class.java)
        compose.waitUntil(5_000) { manager.activeNotifications.any { it.notification.channelId.startsWith(CHANNEL) } }
        val shown = manager.activeNotifications.first { it.notification.channelId.startsWith(CHANNEL) }.notification
        assertTrue("the lock screen shows no sentence", token !in shown.publicVersion.extras.toString())
        states.change { it.copy(lastSearch = 0, chatsTo = 0) }
        wake()
        assertEquals("the same sentence is one commitment", 1, found().size)
    }

    /** His rule of 31 December 2026: no budget and no free service, so nothing is read and he is told why. */
    @Test fun withoutABudgetHisChatsWaitAndHeIsTold() {
        SpendMeter.Store(app).setBudget(SpendMeter.DEEPSEEK, null)
        writeInChat()
        wake()
        assertTrue(found().isEmpty())
        assertEquals(SourceOutcome.NO_BUDGET, states.load().reports[CommitmentSource.CHATS]?.outcome)
        val told = NoticeLedger.of(app).row("service-stopped:${SpendMeter.DEEPSEEK}")
        assertTrue("he was told", told?.state == NoticeState.POSTED)
    }

    @Test fun afterStopAWakeUpDoesNothing() {
        writeInChat()
        ScreenPolicy.stopAll(byOwner = true)
        wake()
        assertTrue(found().isEmpty())
        assertEquals(0, states.load().lastSearch)
    }

    @Test fun theOwnerSetsSourcesAndTimesAndTheyAreKept() {
        compose.onNodeWithTag("eagle-menu").performClick()
        compose.onNodeWithTag("drawer-promises").performScrollTo().performClick()
        compose.waitUntil(5_000) {
            compose.onAllNodes(hasTestTag("promises-loaded")).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("commit-settings").performClick()
        compose.onNodeWithTag("commit-settings-dialog").assertIsDisplayed()
        compose.onNodeWithTag("commit-health").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("commit-source-FILES").performScrollTo().assertIsOff().performClick()
        compose.onNodeWithTag("commit-source-FILES").assertIsOn()
        compose.onNodeWithTag("commit-alerts").performScrollTo().performClick()
        compose.waitForIdle()
        val saved = states.load().settings
        assertTrue(CommitmentSource.FILES in saved.sources)
        assertEquals(CommitmentPace.DAILY, saved.alerts)
    }

    private companion object { const val CHANNEL = "eagle_commitments" }
}
