package org.ecangi.agent.e2e

import android.app.Notification
import android.app.NotificationManager
import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import androidx.work.ListenableWorker
import androidx.work.WorkManager
import androidx.work.testing.TestListenableWorkerBuilder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.ecangi.agent.GroqKeyStore
import org.ecangi.agent.cleanv2.ChatHistoryManager
import org.ecangi.agent.cleanv2.ChatSession
import org.ecangi.agent.cleanv2.ChatTurn
import org.ecangi.agent.cleanv2.components.ChatMessage
import org.ecangi.agent.iaaa.*
import org.ecangi.agent.iaaa.cognitionruntime.CognitionModule
import org.ecangi.agent.iaaa.creative.InsightModule
import org.ecangi.agent.iaaa.deepmemory.*
import org.ecangi.agent.iaaa.governance.StrictLocal
import org.ecangi.agent.iaaa.learning.LearningModule
import org.ecangi.agent.iaaa.modules.ModuleRegistry
import org.ecangi.agent.iaaa.notice.NoticeKind
import org.ecangi.agent.iaaa.notice.NoticePrivacy
import org.ecangi.agent.iaaa.notice.NoticeSettings
import org.ecangi.agent.iaaa.notice.NoticeSound
import org.ecangi.agent.iaaa.predictive.*
import org.ecangi.agent.iaaa.promises.*
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Assume.assumeNotNull
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

/** Dedicated fresh emulator only. Actual native chat, persistence, work entry and local predictive scan in one journey.
 * Test drives the OS worker entry explicitly; not a test of physical-device wake latency, UI touch or live model quality. */
@RunWith(AndroidJUnit4::class)
class OperationalHarmonyJourneyDeviceTest {
    @get:Rule val notices: GrantPermissionRule = GrantPermissionRule.grant(
        *(if (Build.VERSION.SDK_INT >= 33) arrayOf(android.Manifest.permission.POST_NOTIFICATIONS) else emptyArray<String>()))
    private val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
    private val tag = "Fixture" + UUID.randomUUID().toString().replace("-", "").take(16)
    private val project = "harmony-$tag"
    private val session = UUID.randomUUID().toString()
    private val due = LocalDate.now(ZoneId.of("Asia/Beirut")).plusDays(1)
    private val preference = "I love $tag"
    private val sentence = "I promised Karim the $tag plan on $due."
    private val registry get() = ModuleRegistry.forApp(app)
    private val history = mutableListOf<ChatMessage>()
    private val memory = SovereignMemory(MemoryStore(File(app.cacheDir, "journey-notes-$tag.json")),
        MemoryStore(File(app.cacheDir, "journey-trash-$tag.json")))
    private val manager get() = requireNotNull(app.getSystemService(NotificationManager::class.java))

    private suspend fun awaitLearning() {
        val field = DeepMemory::class.java.getDeclaredField("scope").apply { isAccessible = true }
        val scope = field.get(DeepMemory) as CoroutineScope
        withTimeout(30_000) { requireNotNull(scope.coroutineContext[Job]).children.toList().joinAll() }
    }

    private suspend fun turn(prompt: String): AgentAnswer {
        val question = ChatMessage("user", prompt)
        val result = withContext(ChatProject(project)) {
            ChatTurn.run(app, memory, object : ToolAuthorization {
                override suspend fun approved(call: NativeToolCall, arguments: JSONObject) =
                    call.name in setOf(CognitionModule.REASON, CognitionModule.IMPROVE)
            }, prompt, history.toList())
        }
        val reply = ChatTurn.reply(result, AnswerSourceFlow(), { it }, prompt).message
        history += question
        history += reply
        assertTrue("same app screen persistence entry point",
            ChatHistoryManager.saveSessions(app, listOf(ChatSession(session, "Synthetic journey", history.toList(),
                System.currentTimeMillis(), project = project))))
        val persisted = ChatHistoryManager.loadSessions(app).single { it.id == session }
        assertEquals(project, persisted.project)
        assertEquals(history.map { Triple(it.role, it.content, it.timestamp) },
            persisted.messages.map { Triple(it.role, it.content, it.timestamp) })
        return result
    }

    private fun answer(text: String) = ModelTurn(JSONObject().put("mode", "chat").put("answer", text)
        .put("citations", JSONArray()).toString(), finishReason = "stop")

    private suspend fun cognition() {
        var outer = 0
        var inner = 0
        ModelProviderFactory.modelOverride = { object : LLMProvider {
            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
                val system = messages.optJSONObject(0)?.optString("content").orEmpty()
                if (system.contains("End with one JSON object and nothing after it")) {
                    assertEquals(0, tools.length())
                    assertEquals("none", toolChoice)
                    val candidate = if (++inner == 1) "2001" else "2000"
                    return ModelTurn(JSONObject().put("answer", candidate).put("assumptions", JSONArray()).toString(),
                        finishReason = "stop")
                }
                val call = when (++outer) {
                    1 -> NativeToolCall("journey-early", CognitionModule.DISCOVER, "{}")
                    2 -> NativeToolCall("journey-reason", CognitionModule.REASON,
                        """{"kind":"CALCULATION","stakes":"LOW"}""")
                    3 -> NativeToolCall("journey-review", CognitionModule.IMPROVE, "{}")
                    4 -> NativeToolCall("journey-discover", CognitionModule.DISCOVER, "{}")
                    else -> null
                }
                return if (call == null) answer("Synthetic reasoning complete.") else ModelTurn(null, listOf(call))
            }
        } }
        val result = turn("125 * 16")
        val receipts = result.toolResults
        assertEquals(2, inner)
        assertEquals("NO_CURRENT_TYPED_HYPOTHESIS", JSONObject(receipts.single { it.id == "journey-early" }.output).getString("code"))
        val reason = JSONObject(receipts.single { it.id == "journey-reason" }.output)
        assertEquals("VERIFIED", reason.getString("status"))
        assertEquals("2000", reason.getString("answer"))
        val improvement = JSONObject(receipts.single { it.id == "journey-review" }.output)
        assertEquals("SYNTHETIC_OFFLINE_ONLY", improvement.getString("scope"))
        assertEquals("PROPOSED", improvement.getString("status"))
        assertFalse(improvement.getBoolean("applied"))
        assertTrue(improvement.getBoolean("readBack"))
        val discovery = JSONObject(receipts.single { it.id == "journey-discover" }.output)
        assertEquals("OFFLINE_SIMULATION_OR_NOT_TESTED", discovery.getString("scope"))
        assertTrue(discovery.getInt("trials") in 1..128)
        android.util.Log.i("EAGLE_G02", "P15_P16_P17_EXECUTED")
    }

    private suspend fun learnedContext() {
        DeepMemory.enabled = { true }
        ModelProviderFactory.modelOverride = { object : LLMProvider {
            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String) =
                answer("Synthetic preference recorded.")
        } }
        turn(preference)
        awaitLearning()
        val expected = LocalExtractor.extract(preference, rememberOrders = false).single().text
        val learned = DeepMemory.facts(app).all().single { !it.trashed && it.project == project && it.text == expected }
        var seen = false
        ModelProviderFactory.modelOverride = { object : LLMProvider {
            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
                seen = seen || (0 until messages.length()).mapNotNull { messages.optJSONObject(it) }.any {
                    it.optString("role") == "system" && it.optString("content").lineSequence().any { line ->
                        line.contains("${learned.text} [fact:${learned.id} ·")
                    }
                }
                return answer("Synthetic commitment noted.")
            }
        } }
        assertTrue(turn(sentence).text.contains("Synthetic commitment noted."))
        assertTrue("actual next model-bound context includes the stored project fact and provenance", seen)
        awaitLearning()
        assertTrue(DeepMemory.facts(app).healthy())
        android.util.Log.i("EAGLE_G02", "LEARNED_CONTEXT_AND_CHAT_PERSISTED")
    }

    private fun commitmentNotices() = manager.activeNotifications.filter { it.notification.channelId.startsWith("eagle_commitments") }
    private fun predictiveNotices() = manager.activeNotifications.filter { it.notification.channelId.startsWith("eagle-predictive") }

    private fun noticeFields(notice: Notification): List<String> {
        val extras = requireNotNull(notice.extras)
        val keys = listOf(Notification.EXTRA_TITLE, Notification.EXTRA_TEXT, Notification.EXTRA_BIG_TEXT,
            Notification.EXTRA_SUB_TEXT, Notification.EXTRA_SUMMARY_TEXT, Notification.EXTRA_TITLE_BIG)
        return keys.mapNotNull { extras.getCharSequence(it)?.toString() } +
            extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES).orEmpty().map { it.toString() } +
            listOfNotNull(notice.tickerText?.toString())
    }

    private suspend fun commitmentAndPrediction() {
        val saved = ChatHistoryManager.loadSessions(app).single { it.id == session }
        assertEquals(project, saved.project)
        assertEquals(history.map { Triple(it.role, it.content, it.timestamp) },
            saved.messages.map { Triple(it.role, it.content, it.timestamp) })
        val ownerMessage = saved.messages.single { it.role == "user" && it.content == sentence }
        val sourceId = "chat-${ownerMessage.timestamp}"
        val states = CommitmentStateStore(app.filesDir)
        states.change { CommitmentState(CommitmentSettings(sources = setOf(CommitmentSource.CHATS), briefing = false)) }
        assertTrue(registry.setEnabled(CommitmentModule.ID, true, confirmed = true))
        // He set a budget: without one, and without a free service, his chats wait and he is told (31 Dec 2026).
        org.ecangi.agent.iaaa.spend.SpendMeter.Store(app).setBudget(org.ecangi.agent.iaaa.spend.SpendMeter.DEEPSEEK, 5.0)
        var readActual = false
        ModelProviderFactory.modelOverride = { object : LLMProvider {
            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
                assertEquals(0, tools.length())
                val text = messages.getJSONObject(0).getString("content")
                val found = JSONArray()
                if (text.contains("DATA (JSON):")) {
                    val input = JSONArray(text.substringAfter("DATA (JSON):").trim())
                    val actual = (0 until input.length()).map { input.getJSONObject(it) }.firstOrNull {
                        it.optString("sourceId") == sourceId && it.optString("author") == "owner" &&
                            it.optString("body") == sentence
                    }
                    if (actual != null) {
                        readActual = true
                        found.put(JSONObject().put("sourceId", sourceId).put("side", "OWED_BY_OWNER")
                            .put("party", "Karim").put("quote", sentence).put("certainty", "clear"))
                    }
                }
                return ModelTurn(JSONObject().put("commitments", found).put("changes", JSONArray())
                    .put("details", JSONArray()).toString(), finishReason = "stop")
            }
        } }
        assertEquals(ListenableWorker.Result.success(), TestListenableWorkerBuilder<CommitmentWorker>(app).build().doWork())
        assertTrue("actual stored chat record reached the commitment extractor", readActual)
        val store = PromiseStore(app.filesDir)
        val row = store.load().single { it.evidenceQuote == sentence }
        assertEquals(session, row.sourceThreadId)
        assertEquals(sourceId, row.sourceMessageId)
        assertEquals(due, row.due)
        assertEquals(CommitmentChannel.CHAT, row.track?.origin?.channel)
        assertEquals(PromiseStatus.OPEN, row.status)
        withTimeout(10_000) { while (commitmentNotices().none { it.id == 7011 }) delay(100) }
        val actualNotice = commitmentNotices().single { it.id == 7011 }
        val alert = actualNotice.notification
        val public = requireNotNull(alert.publicVersion)
        assertTrue("private version holds the real synthetic quote", noticeFields(alert).any { it.contains(sentence) })
        assertEquals("Eagle", public.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString())
        assertEquals(NoticeKind.PROMISES.label, public.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString())
        assertFalse("generic public fields never contain the marker or quote",
            noticeFields(public).any { it.contains(tag) || it.contains(sentence) })
        android.util.Log.i("EAGLE_G02", "COMMITMENT_REAL_WORKER_AND_PRIVATE_NOTIFICATION")

        // No network connector requests: it enables the existing local promises source lease only.
        assertTrue(registry.setEnabled(InsightModule.ID, true, confirmed = true))
        assertTrue(registry.setEnabled(PredictiveModule.ID, true, confirmed = true))
        val keys = GroqKeyStore(app, "composio")
        assertTrue("separate clean emulator only", keys.read().isBlank())
        try {
            keys.save("offline-journey-fixture-key")
            assertTrue(registry.setEnabled("composio", true, confirmed = true))
            ModelProviderFactory.modelOverride = { error("Predictive scan must not call any model") }
            val runtime = PredictiveRuntime.get(app)
            assertTrue(runtime.configure(registry, promises = true, radar = false, daily = true))
            val token = runtime.consent.value.token
            val result = requireNotNull(runtime.scan(registry, token, background = true))
            val card = result.cards.single { p ->
                p.evidence.any { it.ref == "chat:$session/$sourceId" && it.quote == sentence }
            }
            assertEquals(due, card.due)
            assertEquals(Confidence.RECORDED_ONLY, card.confidence)
            assertTrue("the card would alert absent cross-engine deduplication", card.id in result.batch.alertIds)
            assertTrue(card.id in result.batch.commitmentIds)
            assertTrue(result.limits.isEmpty())
            assertTrue("live authorized predictive lease", runtime.current(registry, result.lease, background = true))
            assertTrue("actual commitment engine follows this source", AndroidPredictiveEvidence(app).commitmentsFollowed())
            assertTrue("actual predictive notification channel and permission are available", PredictiveNotification.allowed(app))
            val prior = predictiveNotices().map { it.id }.toSet()
            assertTrue("clean dedicated fixture has no predictive notice", prior.isEmpty())
            runtime.notify(registry, result)
            assertEquals("commitment engine already follows it: no duplicate predictive alert",
                prior, predictiveNotices().map { it.id }.toSet())
            val still = commitmentNotices().single { it.id == 7011 }
            assertEquals(actualNotice.tag, still.tag)
            assertTrue(noticeFields(still.notification).any { it.contains(sentence) })
            ScreenPolicy.stopAll(byOwner = true)
            assertTrue(runtime.consent.value.token.isEmpty())
            assertNull(runtime.scan(registry, token, background = true))
            ScreenPolicy.resume(byOwner = true)
            assertNull("revoked consent is not resurrected", runtime.scan(registry, token, background = true))
            assertTrue("same module works with a new explicit consent", runtime.configure(registry, true, false, true))
            val fresh = runtime.consent.value.token
            assertNotEquals(token, fresh)
            val control = requireNotNull(runtime.scan(registry, fresh, background = true))
            assertTrue(control.cards.any { it.id == card.id })
            assertNull(runtime.scan(registry, token, background = true))
            assertEquals(PromiseStatus.OPEN, store.load().single { it.id == row.id }.status)
            android.util.Log.i("EAGLE_G02", "PREDICTION_SAME_SOURCE_AND_STOP_FENCE")
        } finally {
            registry.setEnabled(PredictiveModule.ID, false)
            registry.setEnabled("composio", false)
            keys.clear()
        }
    }

    @Test fun ownerJourneyPreservesProofFromChatThroughLearningCommitmentPredictionAndStop() = runBlocking<Unit> {
        assertTrue("fresh Android emulator only", Build.HARDWARE.contains("ranchu") || Build.HARDWARE.contains("goldfish"))
        val instrumentation = InstrumentationRegistry.getArguments()
        val firewall = instrumentation.getString("eagleG02Firewall")
        // It needs a phone cut off from every network, which only dot-final-exam-g02.sh sets up; that script demands a pass.
        assumeNotNull(firewall)
        assertEquals("verified-before-instrumentation", firewall)
        assertEquals(android.os.Process.myUid().toString(), instrumentation.getString("eagleG02TargetUid"))
        assertEquals(InstrumentationRegistry.getInstrumentation().context.applicationInfo.uid.toString(),
            instrumentation.getString("eagleG02TestUid"))
        assertTrue("dedicated clean app instance", ChatHistoryManager.loadSessions(app).isEmpty())
        assertTrue("dedicated clean promise store", PromiseStore(app.filesDir).load().isEmpty())
        listOf("deepseek", "gemini", "groq", "exa", "tavily", "composio", "gmail_direct").forEach {
            assertTrue("no configured credential for synthetic fixture provider", GroqKeyStore(app, it).read().isBlank())
        }
        val priorOff = MemorySwitch.off(app)
        val priorMemory = DeepMemory.enabled
        val priorExtraction = DeepMemory.cloudExtraction(app)
        val priorLocal = StrictLocal.on()
        val priorOverride = ModelProviderFactory.modelOverride
        val priorPrivacy = NoticeSettings.privacy(app)
        val priorCommitmentNotice = NoticeSettings.sound(app, NoticeKind.PROMISES)
        val priorPredictiveNotice = NoticeSettings.sound(app, NoticeKind.PREDICTIVE)
        try {
            WorkManager.getInstance(app).cancelAllWork().result.get()
            ScreenPolicy.resume(byOwner = true)
            NoticeSettings.set(app, NoticePrivacy.PHONE)
            NoticeSettings.set(app, NoticeKind.PROMISES, NoticeSound.SILENT)
            NoticeSettings.set(app, NoticeKind.PREDICTIVE, NoticeSound.SILENT)
            MemorySwitch.set(app, false)
            DeepMemory.setCloudExtraction(app, false)
            StrictLocal.set(app, false)
            DeepMemory.enabled = { false }
            assertTrue(registry.setEnabled(CognitionModule.ID, true))
            assertTrue(registry.setEnabled(LearningModule.ID, true))
            cognition()
            learnedContext()
            commitmentAndPrediction()
            android.util.Log.i("EAGLE_G02", "JOURNEY_COMPLETE")
        } finally {
            awaitLearning()
            WorkManager.getInstance(app).cancelAllWork().result.get()
            registry.setEnabled(CommitmentModule.ID, false)
            registry.setEnabled(CognitionModule.ID, false)
            registry.setEnabled(LearningModule.ID, false)
            registry.setEnabled(InsightModule.ID, false)
            DeepMemory.enabled = priorMemory
            DeepMemory.setCloudExtraction(app, priorExtraction)
            MemorySwitch.set(app, priorOff)
            StrictLocal.set(app, priorLocal)
            ModelProviderFactory.modelOverride = priorOverride
            NoticeSettings.set(app, priorPrivacy)
            NoticeSettings.set(app, NoticeKind.PROMISES, priorCommitmentNotice)
            NoticeSettings.set(app, NoticeKind.PREDICTIVE, priorPredictiveNotice)
            ScreenPolicy.resume(byOwner = true)
            WorkManager.getInstance(app).cancelAllWork().result.get()
            assertTrue("no active scheduled commitment or predictive work after cleanup",
                WorkManager.getInstance(app).getWorkInfosByTag(CommitmentModule.TAG).get().all { it.state.isFinished } &&
                WorkManager.getInstance(app).getWorkInfosByTag("ignacio-module:predictive").get().all { it.state.isFinished })
            assertTrue(GroqKeyStore(app, "composio").read().isBlank())
            android.util.Log.i("EAGLE_G02", "CLEANUP_VERIFIED")
        }
    }
}
