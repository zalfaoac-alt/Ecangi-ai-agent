package org.ecangi.agent.e2e

import android.os.Build
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.ecangi.agent.R
import org.ecangi.agent.cleanv2.CleanChatActivity
import org.ecangi.agent.cleanv2.tr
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
    private fun notVerified() = InstrumentationRegistry.getInstrumentation().targetContext
        .getString(R.string.label_not_verified)
    private fun send(question: String) {
        compose.onNodeWithText("Message Eagle...").performTextInput(question)
        compose.onNodeWithText(question).assertTextContains(question)
        val send = compose.onNodeWithContentDescription("Send")
        try {
            send.assertIsDisplayed()
        } catch (failure: AssertionError) {
            // Preserve the original assertion and its failure. Only collect geometry after it fails.
            runCatching {
                val node = send.fetchSemanticsNode()
                val root = compose.onRoot().fetchSemanticsNode()
                val input = compose.onNodeWithText(question).fetchSemanticsNode()
                android.util.Log.i("EAGLE_SEND_BOUNDS", "sendRoot=${node.boundsInRoot} sendWindow=${node.boundsInWindow} root=${root.boundsInRoot} inputRoot=${input.boundsInRoot} inputWindow=${input.boundsInWindow}")
            }.onFailure { android.util.Log.i("EAGLE_SEND_BOUNDS", "semanticsUnavailable=${it.javaClass.simpleName}") }
            runCatching {
                compose.runOnIdle {
                    val decor = compose.activity.window.decorView
                    val insets = decor.rootWindowInsets
                    android.util.Log.i("EAGLE_SEND_BOUNDS", "window=${decor.width}x${decor.height} imeVisible=${insets?.isVisible(android.view.WindowInsets.Type.ime())} ime=${insets?.getInsets(android.view.WindowInsets.Type.ime())} systemBars=${insets?.getInsets(android.view.WindowInsets.Type.systemBars())}")
                }
            }.onFailure { android.util.Log.i("EAGLE_SEND_BOUNDS", "windowUnavailable=${it.javaClass.simpleName}") }
            throw failure
        }
        // Capture the app window rather than starting device-wide UiAutomation mid-IME edit.
        // This still records real pixels, but does not switch accessibility sessions during typing.
        if (Build.VERSION.SDK_INT >= 26) {
            EmulatorEvidence.capturePixels("01_question_entered", compose.onRoot().captureToImage().asAndroidBitmap())
        }
        compose.onNodeWithText(question).assertTextContains(question)
        send.performClick()
        EmulatorEvidence.capture("02_request_sent")
    }

    @Test fun greetingIsAnsweredNaturallyWithoutASourceNote() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        useFake(FakeModelProvider.Mode.ENVELOPE_CHAT)
        send("hello")
        awaitText("Hello! I can search the web")
        compose.onNodeWithText(ctx.getString(R.string.label_general_answer)).assertDoesNotExist()
        compose.onNodeWithText("json_parse_failed", substring = true).assertDoesNotExist()
        compose.onNodeWithText("{\"mode\"", substring = true).assertDoesNotExist()
        EmulatorEvidence.capture("03_general_answer")
    }

    @Test fun plainProseIsShownNotRejected() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        useFake(FakeModelProvider.Mode.PLAIN_PROSE)
        send("hello")
        awaitText("Hello there, how can I help you today?")
        compose.onNodeWithText(ctx.getString(R.string.label_general_answer)).assertDoesNotExist()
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
        // The flag is a mark on the sentence; its words are said once, in the single note.
        compose.onAllNodesWithText("Later page", substring = true)[0].assertTextContains("⚠", substring = true)
        compose.onAllNodesWithText(ctx.getString(R.string.label_derived), substring = true).assertCountEquals(1)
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
        compose.onNodeWithText(notVerified(), substring = true).assertDoesNotExist()
        compose.onNodeWithText(FakeReadWebTool.TEXT_A).performClick()
        awaitText(tr("اقتباس من المصدر"))
        awaitText(FakeReadWebTool.URL_A)
        EmulatorEvidence.capture("04_quote_dialog_with_url")
        compose.onNodeWithText(tr("إغلاق")).performClick()
        EmulatorEvidence.capture("05_quote_closed")
    }

    @Test fun mixedAnswerShowsSupportedFactAndLabelsOnlyTheBadLine() {
        useFake(FakeModelProvider.Mode.MIXED)
        send("Read the first sample page and test partial citation validity")
        awaitText(FakeReadWebTool.TEXT_A)
        awaitText("Ignacio fixture paraphrase")
        awaitText(notVerified())
        compose.onNodeWithText("تعذّر التحقق", substring = true).assertDoesNotExist()
        EmulatorEvidence.capture("03_mixed_answer_visible")
        compose.onNodeWithText(FakeReadWebTool.TEXT_A).performClick()
        awaitText(tr("اقتباس من المصدر"))
        EmulatorEvidence.capture("04_supported_line_still_clickable")
    }

    @Test fun supportedAnalysisShowsBasisDialog() {
        useFake(FakeModelProvider.Mode.ANALYSIS)
        send("Compare both independent reports")
        awaitText("بينما سجل المصدر الأول 500")
        EmulatorEvidence.capture("03_supported_analysis_displayed")
        compose.onNodeWithText(tr("تحليل")).assertIsDisplayed()
        compose.onNodeWithText("بينما سجل المصدر الأول 500", substring = true).performClick()
        awaitText(tr("أساس التحليل"))
        awaitText(FakeReadWebTool.TEXT_A)
        awaitText(FakeReadWebTool.TEXT_B)
        EmulatorEvidence.capture("04_analysis_basis_dialog")
    }

    @Test fun malformedModelResponseNeverLeaksRawText() {
        useFake(FakeModelProvider.Mode.INVALID)
        send("Check malformed output")
        awaitText(org.ecangi.agent.cleanv2.ChatInternalText.notShown("json_parse_failed", "en"))
        compose.onNodeWithText("json_parse_failed", substring = true).assertDoesNotExist()
        EmulatorEvidence.capture("03_rejection_reason_visible")
        compose.onNodeWithText("[{broken-json]", substring = true).assertDoesNotExist()
        compose.onNodeWithText(notVerified(), substring = true).assertDoesNotExist()
    }

    @Test fun twoTruncatedResponsesShowResponseTruncated() {
        useFake(FakeModelProvider.Mode.TRUNCATED)
        send("Compare the source pages")
        awaitText(org.ecangi.agent.cleanv2.ChatInternalText.notShown("response_truncated", "en"))
        compose.onNodeWithText("response_truncated", substring = true).assertDoesNotExist()
        EmulatorEvidence.capture("03_response_truncated_visible")
        compose.onNodeWithText("json_parse_failed", substring = true).assertDoesNotExist()
    }

    @Test fun stopDuringPendingModelRequestNeverShowsLaterAnswer() {
        val probe = StopFailureEvidence.attach(compose.activity.window)
        try {
            useFake(FakeModelProvider.Mode.WAIT_FOR_STOP)
            StopFailureEvidence.around("send_and_capture") { send("Start a long processing task") }
            StopFailureEvidence.around("await_processing") { awaitText("Thinking...") }
            StopFailureEvidence.around("capture_processing") { EmulatorEvidence.capture("03_processing_in_progress") }
            StopFailureEvidence.around("stop_click") { compose.onNodeWithContentDescription("Stop response").performClick() }
            StopFailureEvidence.around("await_stopped") { awaitText("Request stopped") }
            StopFailureEvidence.around("capture_stopped") { EmulatorEvidence.capture("04_stop_confirmed") }
            compose.onNodeWithText(FakeReadWebTool.TEXT_A).assertDoesNotExist()
            compose.onNodeWithText("Thinking...").assertDoesNotExist()
            StopFailureEvidence.around("capture_no_late_response") { EmulatorEvidence.capture("05_no_late_response") }
        } catch (error: Throwable) {
            StopFailureEvidence.failure(error) {
                // Dump topology, bounds and keys only: no field values or message text in public CI artifacts.
                compose.onAllNodes(SemanticsMatcher("all nodes") { true }, useUnmergedTree = true)
                    .fetchSemanticsNodes().joinToString("\n") { node ->
                        "${node.id} parent=${node.parent?.id} bounds=${node.boundsInRoot} " +
                            node.config.joinToString(",") { it.key.name }
                    }
            }
            throw error
        } finally {
            runCatching { probe?.close() }.onFailure {
                android.util.Log.w("EagleStopEvidence", "FRAME_OBSERVER_CLEANUP ${it.javaClass.name}")
            }
        }
    }
}
