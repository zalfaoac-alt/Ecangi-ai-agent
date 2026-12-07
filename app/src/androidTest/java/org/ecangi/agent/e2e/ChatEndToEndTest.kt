package org.ecangi.agent.e2e

import android.os.Build
import androidx.lifecycle.ViewModelProvider
import org.ecangi.agent.cleanv2.ChatDraftSessionModel
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.ecangi.agent.R
import org.ecangi.agent.cleanv2.ChatHistoryManager
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelProviderFactory
import org.ecangi.agent.iaaa.ModelTurn
import org.json.JSONArray
import org.ecangi.agent.cleanv2.CleanChatActivity
import org.ecangi.agent.iaaa.cite.SourceGroups
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ChatEndToEndTest : InstrumentationBase() {
    @get:org.junit.Rule(order = 2) val compose = createAndroidComposeRule<CleanChatActivity>()

    private fun awaitText(text: String, timeout: Long = 45_000L) {
        compose.waitUntil(timeout) {
            compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
        }
    }
    private fun send(question: String) {
        compose.onNodeWithText("Message Eagle...").performTextInput(question)
        compose.onNodeWithText(question).assertTextContains(question)
        val send = compose.onNodeWithContentDescription("Send")
        // The original displayed assertion is kept; it runs once the keyboard movement has settled.
        UiSettle.settle(compose, send, "send-pre", expectKeyboard = true)
        send.assertIsDisplayed()
        // Capture the app window rather than starting device-wide UiAutomation mid-IME edit.
        // This still records real pixels, but does not switch accessibility sessions during typing.
        if (Build.VERSION.SDK_INT >= 26) {
            EmulatorEvidence.capturePixels("01_question_entered", compose.onRoot().captureToImage().asAndroidBitmap())
        }
        compose.onNodeWithText(question).assertTextContains(question)
        UiSettle.click(compose, send, "send", expectKeyboard = true)
        EmulatorEvidence.capture("02_request_sent")
    }

    @Test fun temporaryDraftCannotCreateADurableBackgroundTask() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val button = ctx.getString(R.string.eagle_chat_background_create)
        val editor = compose.onNode(hasSetTextAction())
        editor.performTextReplacement("synthetic saved chat draft")
        compose.onNodeWithText(button).assertIsDisplayed()
        compose.onNodeWithText("🕶").performClick()
        awaitText("محادثة مؤقتة")
        val draft = "synthetic private fixture"
        editor.performTextReplacement(draft)
        editor.assertTextContains(draft)
        compose.onNodeWithText(button).assertDoesNotExist()
        val tasks = org.ecangi.agent.iaaa.BackgroundTaskStore(ctx.applicationContext.filesDir).list()
        org.junit.Assert.assertFalse(tasks.any { task -> task.steps.any { draft in it.instruction } })
    }

    @Test fun unsentDraftSurvivesRecreationWithoutMakingPrivateChatDurable() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val background = ctx.getString(R.string.eagle_chat_background_create)
        val editor = compose.onNode(hasSetTextAction())
        // Diagnostic only: establish exactly where ownership or text changes. The original UI and
        // persistence assertions below remain in place. Only synthetic text is used.
        var retained: ChatDraftSessionModel? = null
        var retainedSession: String? = null
        fun inspect(stage: String, expected: String, temporary: Boolean, before: Boolean) {
            compose.activityRule.scenario.onActivity { activity ->
                val model = ViewModelProvider(activity)[ChatDraftSessionModel::class.java]
                android.util.Log.i("EagleDraftProbe", "stage=$stage activity=${System.identityHashCode(activity)} " +
                    "model=${System.identityHashCode(model)} length=${model.draftText.length} " +
                    "expectedLength=${expected.length} temporary=${model.temporaryId == model.sessionId} " +
                    "sameModel=${retained === model} sameSession=${retainedSession == model.sessionId} " +
                    "lifecycle=${activity.lifecycle.currentState}")
                assertEquals("$stage: retained text", expected, model.draftText)
                assertEquals("$stage: temporary identity", temporary, model.temporaryId == model.sessionId)
                if (before) { retained = model; retainedSession = model.sessionId }
                else {
                    assertTrue("$stage: Activity recreation must retain the same ViewModel", retained === model)
                    assertEquals("$stage: selected conversation changed", retainedSession, model.sessionId)
                }
            }
        }
        val ordinary = "Unsent ordinary fixture"
        editor.performTextReplacement(ordinary)
        editor.assertTextContains(ordinary)
        inspect("ordinary-before", ordinary, temporary = false, before = true)
        compose.activityRule.scenario.recreate()
        inspect("ordinary-after", ordinary, temporary = false, before = false)
        editor.assertTextContains(ordinary)
        compose.onNodeWithText(background).assertIsDisplayed()

        compose.onNodeWithText("🕶").performClick()
        awaitText("محادثة مؤقتة")
        val hidden = "Unsent private fixture"
        editor.performTextReplacement(hidden)
        editor.assertTextContains(hidden)
        inspect("private-before", hidden, temporary = true, before = true)
        compose.activityRule.scenario.recreate()
        inspect("private-after", hidden, temporary = true, before = false)
        awaitText("محادثة مؤقتة")
        editor.assertTextContains(hidden)
        compose.onNodeWithText(background).assertDoesNotExist()
        val history = org.ecangi.agent.cleanv2.ChatHistoryManager.loadSessions(ctx)
        org.junit.Assert.assertFalse(history.any { row ->
            row.messages.any { hidden in it.content || ordinary in it.content }
        })
    }

    @Test fun failedDeepResearchDoesNotSilentlySendOrSaveARegularAnswer() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val calls = java.util.concurrent.atomic.AtomicInteger()
        val reachedDeepPlanner = java.util.concurrent.atomic.AtomicBoolean()
        val fallback = "Synthetic regular-answer fallback must remain unused"
        val question = "Please do an in-depth study of synthetic bridge material."
        org.ecangi.agent.iaaa.ModelProviderFactory.modelOverride = {
            object : org.ecangi.agent.iaaa.LLMProvider {
                override suspend fun complete(messages: org.json.JSONArray, tools: org.json.JSONArray, toolChoice: String):
                    org.ecangi.agent.iaaa.ModelTurn {
                    calls.incrementAndGet()
                    val deepPlan = messages.optJSONObject(messages.length() - 1)?.optString("content").orEmpty()
                        .startsWith("Research request: $question\n")
                    if (deepPlan) reachedDeepPlanner.set(true)
                    val reply = if (deepPlan) """{"queries":[]}"""
                        else """{"mode":"chat","answer":"$fallback","citations":[]}"""
                    return org.ecangi.agent.iaaa.ModelTurn(reply)
                }
            }
        }
        send(question)
        val notice = "In-depth research did not complete."
        awaitText(notice)
        compose.onNodeWithText(notice, substring = true).assertIsDisplayed()
        compose.onNodeWithText(fallback, substring = true).assertDoesNotExist()
        org.junit.Assert.assertTrue("The actual deep planner received the request", reachedDeepPlanner.get())
        assertEquals("No second completion after the empty deep research plan", 1, calls.get())
        val history = org.ecangi.agent.cleanv2.ChatHistoryManager.loadSessions(ctx)
        val request = history.single { session -> session.messages.any { it.content == question } }
        org.junit.Assert.assertTrue(request.messages.none { it.role == "assistant" })
    }

    @Test fun unattendedTurnDoesNotSendForegroundHistoryOrOfferPrivateTools() = runBlocking {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
        val folder = java.io.File(ctx.cacheDir, "scheduled-privacy-" + java.util.UUID.randomUUID())
        check(folder.mkdirs())
        try {
            val memory = org.ecangi.agent.iaaa.SovereignMemory(
                org.ecangi.agent.iaaa.MemoryStore(java.io.File(folder, "memory.json")),
                org.ecangi.agent.iaaa.MemoryStore(java.io.File(folder, "trash.json"))
            )
            val privateMarker = "SYNTHETIC PRIVATE CONTEXT " + java.util.UUID.randomUUID()
            memory.remember("schedule-fixture", privateMarker)
            val packets = mutableListOf<Pair<String, Set<String>>>()
            ModelProviderFactory.modelOverride = {
                object : LLMProvider {
                    override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
                        val names = (0 until tools.length()).map {
                            tools.getJSONObject(it).getJSONObject("function").getString("name")
                        }.toSet()
                        packets += messages.toString() to names
                        return ModelTurn("""{"mode":"chat","answer":"Hello.","citations":[]}""")
                    }
                }
            }
            val history = listOf(org.ecangi.agent.cleanv2.components.ChatMessage("user", privateMarker))
            val answer = withContext(org.ecangi.agent.iaaa.phone.PhoneIntents.Unattended) {
                org.ecangi.agent.cleanv2.ChatTurn.run(ctx, memory, org.ecangi.agent.iaaa.DenyAllAuthorizations(),
                    "Say hello.", history)
            }
            assertTrue(answer.text.contains("Hello."))
            assertTrue("The actual provider boundary must be exercised", packets.isNotEmpty())
            val allowed = setOf("arithmetic", "get_time", "web_search", "read_web_page")
            packets.forEach { (messages, names) ->
                assertFalse("Private foreground context reached the provider", privateMarker in messages)
                assertTrue("A private or state-changing tool was exposed", allowed.containsAll(names))
            }
            assertTrue("Public research remains available", packets.first().second.contains("web_search"))
        } finally { folder.deleteRecursively() }
        Unit
    }

    @Test fun memoryDeletionRejectsStalePreviewAndFreshReviewMovesExactRecords() = runBlocking {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
        val folder = java.nio.file.Files.createTempDirectory(ctx.cacheDir.toPath(), "review-memory").toFile()
        try {
            fun open() = org.ecangi.agent.iaaa.SovereignMemory(
                org.ecangi.agent.iaaa.MemoryStore(java.io.File(folder, "active.json")),
                org.ecangi.agent.iaaa.MemoryStore(java.io.File(folder, "trash.json")))
            val memory = open()
            val target = memory.remember("fixture", "original synthetic value")
            val untouched = memory.remember("unrelated", "not being deleted")
            val approvals = org.ecangi.agent.cleanv2.SessionToolApproval.forChat()
            ModelProviderFactory.modelOverride = {
                object : LLMProvider {
                    override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
                        if (toolChoice == "none" || (0 until messages.length()).any {
                                messages.optJSONObject(it)?.optString("role") == "tool"
                            }) return ModelTurn("""{"mode":"chat","answer":"The memory request was processed.","citations":[]}""")
                        return ModelTurn(null, listOf(org.ecangi.agent.iaaa.NativeToolCall(
                            "synthetic-forget", "forget", """{"key":"fixture"}""")))
                    }
                }
            }
            suspend fun attempt(change: suspend (String) -> Unit): org.ecangi.agent.iaaa.ToolExecutionRecord =
                kotlinx.coroutines.coroutineScope {
                    val job = async { org.ecangi.agent.cleanv2.ChatTurn.run(ctx, memory, approvals,
                        "Move the memory notes under fixture to trash.", emptyList()) }
                    val card = withTimeout(15_000) { approvals.pending.filterNotNull().first() }
                    assertEquals("forget", card.tool)
                    assertTrue(card.preview.contains(target.value))
                    assertTrue(card.preview.contains(target.id))
                    assertTrue(card.preview.contains(target.timestamp.toString()))
                    assertFalse(card.preview.contains(untouched.id))
                    change(card.preview)
                    approvals.decide(card.id, true)
                    job.await().toolResults.single { it.name == "forget" }
                }
            var lateId = ""
            val denied = attempt { preview ->
                val tool = org.ecangi.agent.iaaa.deepmemory.MemoryBackup.guardMemoryTool(ctx,
                    org.ecangi.agent.iaaa.tools.RememberNativeTool(memory))
                val written = org.json.JSONObject(tool.execute(org.json.JSONObject()
                    .put("key", "fixture").put("value", "new synthetic entry")))
                lateId = written.getString("id")
                assertFalse(preview.contains(lateId))
            }
            assertFalse(denied.success)
            assertTrue(denied.output.contains("MEMORY_REVIEW_CHANGED"))
            assertTrue(open().trashed().isEmpty())
            assertEquals(setOf(target.id, lateId, untouched.id), open().recallAll().map { it.id }.toSet())
            val success = attempt { preview -> assertTrue(preview.contains(lateId)) }
            assertTrue(success.success)
            assertEquals(2, org.json.JSONObject(success.output).getInt("removed"))
            assertEquals(setOf(target.id, lateId), open().trashed().map { it.id }.toSet())
            assertEquals(listOf(untouched), open().recallAll())
        } finally { folder.deleteRecursively() }
        Unit
    }

    @Test fun attachmentTextReachesOnlyTheApprovedPrimaryProviderBoundary() = runBlocking {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
        val docs = java.io.File(ctx.filesDir, "documents").apply { mkdirs() }
        val file = java.io.File.createTempFile("d1-transfer-", ".txt", docs)
        val word = "Synthetic document marker " + java.util.UUID.randomUUID()
        file.writeText(word)
        try {
            val memory = org.ecangi.agent.iaaa.SovereignMemory(org.ecangi.agent.iaaa.MemoryStore(
                java.io.File(ctx.cacheDir, file.name + ".memory")))
            val packets = mutableListOf<JSONArray>()
            ModelProviderFactory.modelOverride = {
                object : LLMProvider {
                    override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
                        packets += JSONArray(messages.toString())
                        return ModelTurn("""{"mode":"chat","answer":"Fixture acknowledged.","citations":[]}""")
                    }
                }
            }
            val prompt = "Summarize the attached document."
            val gate = org.ecangi.agent.cleanv2.SessionToolApproval.forChat()
            for (approve in listOf(false, true)) {
                val request = async {
                    try {
                        org.ecangi.agent.cleanv2.ChatTurn.run(ctx, memory, gate, prompt, emptyList()) {
                            org.ecangi.agent.cleanv2.FilePickerHelper.preparePrompt(ctx, prompt, file.name)
                        }
                    } catch (_: org.ecangi.agent.cleanv2.ModelAttachmentConsent.Refused) { null }
                }
                val card = withTimeout(15_000) { gate.pending.filterNotNull().first() }
                assertEquals(org.ecangi.agent.cleanv2.ModelAttachmentConsent.TOOL, card.tool)
                assertEquals("DeepSeek (api.deepseek.com)", card.target)
                assertTrue(card.preview.contains(file.name))
                assertTrue(card.preview.contains(word))
                assertTrue("No model transport may run before approval", packets.isEmpty())
                gate.decide(card.id, approve)
                if (!approve) {
                    org.junit.Assert.assertNull(request.await())
                    assertTrue("Denial must not call any provider", packets.isEmpty())
                } else {
                    org.junit.Assert.assertNotNull(request.await())
                    assertTrue(packets.isNotEmpty())
                    val first = packets.first()
                    val sent = first.getJSONObject(first.length() - 1).getString("content")
                    assertEquals(card.preview, sent)
                }
            }
        } finally { file.delete() }
        Unit
    }

    @Test fun greetingIsAnsweredNaturallyWithGeneralLabel() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        useFake(FakeModelProvider.Mode.ENVELOPE_CHAT)
        send("hello")
        awaitText("Hello! I can search the web")
        awaitText(ctx.getString(R.string.label_general_answer))
        compose.onNodeWithText("json_parse_failed", substring = true).assertDoesNotExist()
        compose.onNodeWithText("{\"mode\"", substring = true).assertDoesNotExist()
        EmulatorEvidence.capture("03_general_answer")
    }

    @Test fun plainProseIsShownNotRejected() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        useFake(FakeModelProvider.Mode.PLAIN_PROSE)
        send("hello")
        awaitText("Hello there, how can I help you today?")
        awaitText(ctx.getString(R.string.label_general_answer))
        compose.onNodeWithText("json_parse_failed", substring = true).assertDoesNotExist()
        EmulatorEvidence.capture("03_plain_prose_shown")
    }

    @Test fun researchAnswerShowsCitationAndLabelsOnlyUnsupportedNumber() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        useFake(FakeModelProvider.Mode.ENVELOPE_RESEARCH)
        send("How many units are in the first report?")
        awaitText(FakeReadWebTool.TEXT_A)
        awaitText("A later page claims 900 units")
        compose.onAllNodesWithText(ctx.getString(R.string.label_not_verified), substring = true).assertCountEquals(1)
        awaitText(ctx.getString(R.string.source_coverage, 1, 2))
        EmulatorEvidence.capture("03_research_answer")
        compose.onNodeWithText(SourceGroups.display(FakeReadWebTool.URL_A), substring = true).performClick()
        awaitText(ctx.getString(R.string.quote_dialog_title))
        awaitText(FakeReadWebTool.TEXT_A)
        awaitText(FakeReadWebTool.URL_A)
        EmulatorEvidence.capture("04_citation_dialog")
        compose.onNodeWithText(ctx.getString(R.string.action_close)).performClick()
    }

    @Test fun richAnswerDrawsTableBoldAndFlagsEachStatement() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        useFake(FakeModelProvider.Mode.ENVELOPE_RICH)
        send("Compare the reports in a table")
        awaitText("Summary")
        awaitText(FakeReadWebTool.TEXT_A)
        awaitText("Later page")
        awaitText(ctx.getString(R.string.source_coverage, 1, 6))
        compose.onNodeWithText("**", substring = true).assertDoesNotExist()
        compose.onNodeWithText("|---", substring = true).assertDoesNotExist()
        compose.onAllNodesWithText("Units").assertCountEquals(1)
        compose.onAllNodesWithText(ctx.getString(R.string.label_not_verified), substring = true).assertCountEquals(5)
        compose.onAllNodesWithText("Later page", substring = true)[0]
            .assertTextContains(ctx.getString(R.string.label_not_verified), substring = true)
        compose.onAllNodesWithText(ctx.getString(R.string.label_derived), substring = true).assertCountEquals(0)
        EmulatorEvidence.capture("03_rich_answer_table")
        // The workspace and large font can shorten the viewport; a composed chip is not necessarily visible.
        compose.onNodeWithText(SourceGroups.display(FakeReadWebTool.URL_A), substring = true)
            .performScrollTo().assertIsDisplayed().performClick()
        awaitText(ctx.getString(R.string.quote_dialog_title))
        awaitText(FakeReadWebTool.TEXT_A)
        EmulatorEvidence.capture("04_sources_dialog")
        compose.onNodeWithText(ctx.getString(R.string.action_close)).performClick()
        // Leaving and coming back rebuilds the screen: every label must still be there.
        compose.activityRule.scenario.recreate()
        awaitText("Later page")
        awaitText(ctx.getString(R.string.source_coverage, 1, 6))
        compose.onAllNodesWithText(ctx.getString(R.string.label_not_verified), substring = true).assertCountEquals(5)
        compose.onAllNodesWithText(ctx.getString(R.string.label_derived), substring = true).assertCountEquals(0)
        compose.onNodeWithText(ctx.getString(R.string.label_verification_unavailable)).assertDoesNotExist()
        EmulatorEvidence.capture("05_labels_after_recreate")
    }

    @Test fun supportedFactHasClickableQuoteAndRealLedgerUrl() {
        useFake(FakeModelProvider.Mode.FACT)
        send("Read the first sample page")
        awaitText(FakeReadWebTool.TEXT_A)
        EmulatorEvidence.capture("03_supported_fact_displayed")
        compose.onNodeWithText("غير موثّق").assertDoesNotExist()
        compose.onNodeWithText(FakeReadWebTool.TEXT_A).performClick()
        awaitText("اقتباس من المصدر")
        awaitText(FakeReadWebTool.URL_A)
        EmulatorEvidence.capture("04_quote_dialog_with_url")
        compose.onNodeWithText("إغلاق").performClick()
        EmulatorEvidence.capture("05_quote_closed")
    }

    @Test fun mixedAnswerShowsSupportedFactAndLabelsOnlyTheBadLine() {
        useFake(FakeModelProvider.Mode.MIXED)
        send("Read the first sample page and test partial citation validity")
        awaitText(FakeReadWebTool.TEXT_A)
        awaitText("Ignacio fixture paraphrase")
        awaitText("غير موثّق")
        compose.onNodeWithText("تعذّر التحقق", substring = true).assertDoesNotExist()
        EmulatorEvidence.capture("03_mixed_answer_visible")
        compose.onNodeWithText(FakeReadWebTool.TEXT_A).performClick()
        awaitText("اقتباس من المصدر")
        EmulatorEvidence.capture("04_supported_line_still_clickable")
    }

    @Test fun supportedAnalysisShowsBasisDialog() {
        useFake(FakeModelProvider.Mode.ANALYSIS)
        send("Compare both independent reports")
        awaitText("بينما سجل المصدر الأول 500")
        EmulatorEvidence.capture("03_supported_analysis_displayed")
        compose.onNodeWithText("تحليل").assertIsDisplayed()
        compose.onNodeWithText("بينما سجل المصدر الأول 500", substring = true).performClick()
        awaitText("أساس التحليل")
        awaitText(FakeReadWebTool.TEXT_A)
        awaitText(FakeReadWebTool.TEXT_B)
        EmulatorEvidence.capture("04_analysis_basis_dialog")
    }

    @Test fun malformedModelResponseNeverLeaksRawText() {
        useFake(FakeModelProvider.Mode.INVALID)
        send("Check malformed output")
        awaitText("json_parse_failed")
        EmulatorEvidence.capture("03_rejection_reason_visible")
        compose.onNodeWithText("[{broken-json]", substring = true).assertDoesNotExist()
        compose.onNodeWithText("غير موثّق").assertDoesNotExist()
    }

    @Test fun twoTruncatedResponsesShowResponseTruncated() {
        useFake(FakeModelProvider.Mode.TRUNCATED)
        send("Compare the source pages")
        awaitText("response_truncated")
        EmulatorEvidence.capture("03_response_truncated_visible")
        compose.onNodeWithText("json_parse_failed", substring = true).assertDoesNotExist()
    }

    @Test fun stopDuringPendingModelRequestNeverShowsLaterAnswer() = stopScenario(immediate = false)

    /**
     * Separate regression: Stop is invoked while the composer is still moving (keyboard dismissal in
     * progress), without waiting for the UI to settle. The click is delivered through the node's semantics
     * OnClick action so that a moving touch target cannot hide a real product cancellation race.
     */
    @Test fun immediateStopDuringUiTransitionNeverShowsLaterAnswer() = stopScenario(immediate = true)

    private fun stopScenario(immediate: Boolean) {
        useFake(FakeModelProvider.Mode.WAIT_FOR_STOP)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val entered = CompletableDeferred<Unit>()
        val lateReply = CompletableDeferred<Unit>()
        val finished = CompletableDeferred<Unit>()
        val phase = java.util.concurrent.atomic.AtomicReference("before-stop")
        val prompt = "Start a long processing task"
        val answer = FakeReadWebTool.TEXT_A
        val provider = object : LLMProvider {
            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
                entered.complete(Unit)
                return try {
                    awaitCancellation()
                } catch (_: CancellationException) {
                    // Provenance: which test phase was active when cancellation reached the provider.
                    android.util.Log.i("EagleD0Stop", "provider-cancelled phase=${phase.get()} " +
                        "thread=${Thread.currentThread().name} t=${android.os.SystemClock.uptimeMillis()}")
                    // A provider that returns a final value after cancellation must not publish it.
                    lateReply.complete(Unit)
                    ModelTurn(answer)
                } finally {
                    finished.complete(Unit)
                }
            }
        }
        ModelProviderFactory.modelOverride = { provider }
        val touches = ApprovalTouchEvidence()
        compose.activityRule.scenario.onActivity { touches.attach(it.window) }
        try {
            send(prompt)
            if (!immediate) awaitText("Thinking...")
            compose.waitUntil(45_000) { entered.isCompleted }
            if (!immediate) EmulatorEvidence.capture("03_processing_in_progress")
            touches.markSend()
            val stop = compose.onNodeWithContentDescription("Stop response")
            phase.set("stop-invoked")
            android.util.Log.i("EagleD0Stop", "stop-invoked immediate=$immediate t=${android.os.SystemClock.uptimeMillis()}")
            if (immediate) {
                stop.assertExists().performSemanticsAction(SemanticsActions.OnClick)
            } else {
                UiSettle.click(compose, stop, "stop", expectKeyboard = false, assertDisplayed = true)
            }
            awaitText("تم إيقاف الطلب")
            phase.set("after-stop-message")
            assertTrue("Stop cancellation must reach the waiting provider", lateReply.isCompleted)
            assertTrue("Stop must finish the model call", finished.isCompleted)
            EmulatorEvidence.capture("04_stop_confirmed")
            compose.onNodeWithText(answer).assertDoesNotExist()
            compose.onNodeWithText("Thinking...").assertDoesNotExist()
            val turns = ChatHistoryManager.loadSessions(context).flatMap { it.messages }
            assertTrue("the tested request must have been saved", turns.any { it.role == "user" && it.content == prompt })
            assertFalse("no cancelled assistant reply may be persisted", turns.any { it.role == "assistant" })
            EmulatorEvidence.capture("05_no_late_response")
        } finally {
            android.util.Log.i("EagleD0Stop", "immediate=$immediate phase=${phase.get()} providerEntered=${entered.isCompleted} " +
                "cancellationReachedProvider=${lateReply.isCompleted} providerFinished=${finished.isCompleted}; ${touches.summary()}")
            phase.set("teardown")
            InstrumentationRegistry.getInstrumentation().runOnMainSync { touches.detach() }
        }
    }
}
