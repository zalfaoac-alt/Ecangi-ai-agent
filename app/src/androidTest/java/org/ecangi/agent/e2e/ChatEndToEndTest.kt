package org.ecangi.agent.e2e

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
        useFake(FakeModelProvider.Mode.LATE_AFTER_STOP)
        send("Start a long processing task")
        awaitText("Thinking...")
        compose.onNodeWithContentDescription("Stop response").performClick()
        awaitText("تم إيقاف الطلب")
        Thread.sleep(8_000)   // the late answer is produced 3 s after Stop; wait past it
        compose.waitForIdle()
        compose.onNodeWithText("LATE-ANSWER-7731").assertDoesNotExist()
        EmulatorEvidence.capture("06_late_answer_blocked")
    }
    @Test fun globalStopButtonCancelsPendingAnswerAndPersistsUntilOwnerResumes() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val policy = org.ecangi.agent.iaaa.screen.ScreenPolicy
        useFake(FakeModelProvider.Mode.WAIT_FOR_STOP)
        try {
            send("Start a long processing task")
            awaitText("Thinking...")
            compose.onNodeWithText("إيقاف Eagle").performClick()
            awaitText("تفعيل Eagle")
            awaitText("تم إيقاف الطلب")
            compose.onNodeWithText("Thinking...").assertDoesNotExist()
            org.junit.Assert.assertTrue(policy.stopped.get())
            org.junit.Assert.assertTrue(ctx.getSharedPreferences("eagle_stop", 0).getBoolean("stopped", false))
            compose.activityRule.scenario.recreate()
            awaitText("تفعيل Eagle")
            compose.onNodeWithText("تفعيل Eagle").performClick()
            awaitText("إيقاف Eagle")
            org.junit.Assert.assertFalse(policy.stopped.get())
        } finally {
            compose.runOnUiThread { policy.resume(byOwner = true) }
        }
    }
    @Test fun denyingTaskInPanelPostsCancellationNotice() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val store = org.ecangi.agent.iaaa.execution.ExecutionTasks.store(ctx)
        val manager = requireNotNull(ctx.getSystemService(android.app.NotificationManager::class.java))
        val task = store.create("رفض مهمة تجريبية", "synthetic evidence", listOf(
            org.ecangi.agent.iaaa.execution.ExecutionStore.Step("synthetic-step", "Test step", "save_to_file", "{}", "fixture")))
        val event = org.ecangi.agent.iaaa.execution.TaskMachine.Event.NEEDS_APPROVAL
        val id = ("exec:" + task.id).hashCode() and Int.MAX_VALUE
        try {
            org.junit.Assert.assertNotNull(store.apply(task.id, event))
            compose.onNodeWithText("المهام الطويلة").performClick()
            awaitText("رفض")
            compose.onNodeWithText("رفض").performClick()
            compose.waitUntil(10_000) {
                manager.activeNotifications.any { it.id == id && it.notification.extras
                    .getCharSequence(android.app.Notification.EXTRA_TEXT).toString().contains("تم إلغاء المهمة") }
            }
            org.junit.Assert.assertEquals(org.ecangi.agent.iaaa.execution.TaskMachine.State.CANCELLED, store.get(task.id)!!.state)
        } finally {
            if (store.get(task.id)?.state?.terminal == false) org.ecangi.agent.iaaa.execution.TaskRunner.cancel(store, task.id)
            store.delete(task.id)
            manager.cancel(id)
        }
    }
}
