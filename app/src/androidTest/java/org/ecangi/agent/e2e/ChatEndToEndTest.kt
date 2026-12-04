package org.ecangi.agent.e2e

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.ecangi.agent.R
import org.ecangi.agent.cleanv2.CleanChatActivity
import org.ecangi.agent.iaaa.cite.SourceGroups
import org.junit.Assert.assertEquals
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
        EmulatorEvidence.capture("01_question_entered")
        compose.onNodeWithContentDescription("Send").performClick()
        EmulatorEvidence.capture("02_request_sent")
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
        awaitText("According to the first report")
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
        awaitText("Summary: the first report counts 500 units")
        awaitText("Later page")
        awaitText(ctx.getString(R.string.source_coverage, 2, 4))
        compose.onNodeWithText("**", substring = true).assertDoesNotExist()
        compose.onNodeWithText("|---", substring = true).assertDoesNotExist()
        compose.onAllNodesWithText("Units").assertCountEquals(1)
        compose.onAllNodesWithText(ctx.getString(R.string.label_not_verified), substring = true).assertCountEquals(1)
        compose.onAllNodesWithText("Later page", substring = true)[0]
            .assertTextContains(ctx.getString(R.string.label_not_verified), substring = true)
        compose.onAllNodesWithText(ctx.getString(R.string.label_derived), substring = true).assertCountEquals(1)
        EmulatorEvidence.capture("03_rich_answer_table")
        compose.onNodeWithText(SourceGroups.display(FakeReadWebTool.URL_A), substring = true).performClick()
        awaitText(ctx.getString(R.string.quote_dialog_title))
        awaitText(FakeReadWebTool.TEXT_A)
        EmulatorEvidence.capture("04_sources_dialog")
        compose.onNodeWithText(ctx.getString(R.string.action_close)).performClick()
        // Leaving and coming back rebuilds the screen: every label must still be there.
        compose.activityRule.scenario.recreate()
        awaitText("Later page")
        awaitText(ctx.getString(R.string.source_coverage, 2, 4))
        compose.onAllNodesWithText(ctx.getString(R.string.label_not_verified), substring = true).assertCountEquals(1)
        compose.onAllNodesWithText(ctx.getString(R.string.label_derived), substring = true).assertCountEquals(1)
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

    @Test fun stopDuringPendingModelRequestNeverShowsLaterAnswer() {
        useFake(FakeModelProvider.Mode.WAIT_FOR_STOP)
        send("Start a long processing task")
        awaitText("Thinking...")
        EmulatorEvidence.capture("03_processing_in_progress")
        compose.onNodeWithContentDescription("Stop response").performClick()
        awaitText("تم إيقاف الطلب")
        EmulatorEvidence.capture("04_stop_confirmed")
        compose.onNodeWithText(FakeReadWebTool.TEXT_A).assertDoesNotExist()
        compose.onNodeWithText("Thinking...").assertDoesNotExist()
        EmulatorEvidence.capture("05_no_late_response")
    }

    @Test fun lateAnswerArrivingAfterStopIsNeverShown() {
        useFake(FakeModelProvider.Mode.ENVELOPE_CHAT)
        val pending = java.util.concurrent.atomic.AtomicReference<
            kotlin.coroutines.Continuation<org.ecangi.agent.iaaa.ModelTurn>?>()
        val plannerStub = FakeModelProvider(FakeModelProvider.Mode.ENVELOPE_CHAT)
        val finished = java.util.concurrent.atomic.AtomicBoolean(false)
        val late = org.ecangi.agent.iaaa.ModelTurn(
            """{"mode":"chat","answer":"LATE-ANSWER-7731","citations":[]}""", finishReason = "stop")
        org.ecangi.agent.iaaa.ModelProviderFactory.modelOverride = {
            object : org.ecangi.agent.iaaa.LLMProvider {
                override suspend fun complete(messages: org.json.JSONArray, tools: org.json.JSONArray, toolChoice: String):
                    org.ecangi.agent.iaaa.ModelTurn {
                    if ((0 until tools.length()).any { i ->
                            tools.optJSONObject(i)?.optJSONObject("function")?.optString("name") == "submit_plan"
                        }) return plannerStub.complete(messages, tools, toolChoice)
                    // Plain suspendCoroutine explicitly permits the fixture to reply after cancellation.
                    return kotlin.coroutines.suspendCoroutine { next ->
                        check(pending.compareAndSet(null, next))
                        if (finished.get()) pending.getAndSet(null)?.resumeWith(Result.success(late))
                    }
                }
            }
        }
        try {
            // Do not depend on API-specific keyboard focus or a touch target under the IME.
            // Invoke the real Send button; its absence still fails the test.
            compose.waitUntil(12_000) { compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().size == 1 }
            compose.onNode(hasSetTextAction()).performTextReplacement("Please give a delayed reply")
            val sendButton = hasContentDescription("Send") and hasClickAction()
            compose.waitUntil(12_000) { compose.onAllNodes(sendButton).fetchSemanticsNodes().size == 1 }
            compose.onNode(sendButton).performSemanticsAction(SemanticsActions.OnClick) { check(it()) }
            compose.waitUntil(12_000) { pending.get() != null }
            compose.onNodeWithContentDescription("Stop response").performSemanticsAction(SemanticsActions.OnClick) { check(it()) }
            awaitText("تم إيقاف الطلب")
            requireNotNull(pending.getAndSet(null)).resumeWith(Result.success(late))
            compose.waitUntil(12_000) { compose.onAllNodesWithText("Thinking...").fetchSemanticsNodes().isEmpty() }
            compose.onNodeWithText("LATE-ANSWER-7731", substring = true).assertDoesNotExist()
            EmulatorEvidence.capture("06_late_answer_blocked")
        } finally {
            // Always release the non-cancellable fixture, including if an assertion failed.
            finished.set(true)
            pending.getAndSet(null)?.resumeWith(Result.success(late))
        }
    }
}
