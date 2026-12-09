package org.ecangi.agent.e2e

import android.util.Log
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import androidx.test.platform.app.InstrumentationRegistry
import org.ecangi.agent.R
import org.ecangi.agent.cleanv2.CleanChatActivity
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelProviderFactory
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.NativeToolCall
import org.ecangi.agent.iaaa.live.LiveExecutionJournal
import org.ecangi.agent.iaaa.live.LivePhase
import org.ecangi.agent.iaaa.live.LiveTool
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.coroutineContext

/** A synthetic provider drives the existing app; navigation, journal and file guard are unmodified. */
@RunWith(AndroidJUnit4::class)
class ApprovalTraceAcceptanceTest : InstrumentationBase() {
    @get:Rule(order = 2) val compose = createAndroidComposeRule<CleanChatActivity>()

    @Test fun nativeApprovalWaitIsVisibleAndDenialHasNoWrite() = exercise(background = false)

    @Test fun saveApprovalRemainsPendingWhileStoppedAndIsVisibleOnReturn() = exercise(background = true)

    @Test fun recreatingWithApprovalPendingClosesItWithoutDispatchingTheWrite() =
        exercise(background = false, recreatePending = true)

    private fun exercise(background: Boolean, recreatePending: Boolean = false) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val filename = "approval-${UUID.randomUUID().toString().take(12)}.txt"
        val output = File(context.filesDir, "agent_outputs/$filename")
        val modelCalls = AtomicInteger()
        val journal = AtomicReference<LiveExecutionJournal?>()
        var dialogSeen = false
        var stopped = false
        var reachedStoppedState = false
        val prompt = "Save the draft inside Eagle."
        var waitingWhileStopped = false
        val providerEntered = CompletableDeferred<Unit>()
        val allowToolProposal = CompletableDeferred<Unit>()
        val sendMode = InstrumentationRegistry.getArguments().getString("eagleD2Send", "original")
        val step = AtomicReference("setup")
        fun stage(value: String) {
            step.set(value)
            Log.i("EagleD2ApprovalStage", "background=$background recreate=$recreatePending mode=$sendMode stage=$value")
        }
        fun phases() = journal.get()?.recentTransitions().orEmpty().filter { it.tool == LiveTool.SAVE_FILE }
        useFake(FakeModelProvider.Mode.ENVELOPE_CHAT)
        val provider = object : LLMProvider {
            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
                if (modelCalls.getAndIncrement() == 0) {
                    journal.set(coroutineContext[LiveExecutionJournal])
                    Log.i("EagleD2ApprovalStage", "background=$background recreate=$recreatePending mode=$sendMode event=fixture_entered")
                    providerEntered.complete(Unit)
                    if (background) allowToolProposal.await()
                    val args = JSONObject().put("filename", filename).put("content", "Local diagnostic sample.")
                    return ModelTurn(null, listOf(NativeToolCall("approval-trace-save", "save_to_file", args.toString())))
                }
                return ModelTurn("""{"mode":"chat","answer":"The local operation was declined.","citations":[]}""")
            }
        }
        ModelProviderFactory.modelOverride = { provider }
        val touches = ApprovalTouchEvidence()
        try {
            compose.activityRule.scenario.onActivity { touches.attach(it.window) }
            compose.onNodeWithText("Message Eagle...").performTextInput(prompt)
            touches.markSend()
            stage("send")
            if (background && sendMode == "settled") {
                UiSettle.click(compose, compose.onNodeWithContentDescription("Send"), "d2-approval-send", expectKeyboard = true)
            } else {
                compose.onNodeWithContentDescription("Send").performClick()
            }
            if (background) {
                stage("await-provider-entry")
                runBlocking { withTimeout(45_000) { providerEntered.await() } }
                val scenario = compose.activityRule.scenario
                stage("move-to-created")
                scenario.moveToState(Lifecycle.State.CREATED)
                stopped = true
                reachedStoppedState = true
                stage("release-proposal-and-await-waiting-approval")
                allowToolProposal.complete(Unit)
                val report = checkNotNull(journal.get()) { "missing native approval journal" }
                runBlocking {
                    withTimeout(45_000) {
                        report.events.first { rows ->
                            rows.any { it.tool == LiveTool.SAVE_FILE && it.phase == LivePhase.WAITING_APPROVAL }
                        }
                    }
                }
                waitingWhileStopped = scenario.state == Lifecycle.State.CREATED
                assertTrue("approval must be pending before foreground return", waitingWhileStopped)
                assertFalse("no file may be created while the activity is stopped", output.exists())
                stage("resume-activity")
                scenario.moveToState(Lifecycle.State.RESUMED)
                stopped = false
            }
            stage("await-modal-preview")
            val preview = hasText(filename) and hasAnyAncestor(isDialog())
            compose.waitUntil(45_000) { compose.onAllNodes(preview).fetchSemanticsNodes().isNotEmpty() }
            compose.onNode(preview).assertIsDisplayed()
            dialogSeen = true
            assertTrue("native journal must record waiting before the decision",
                phases().any { it.phase == LivePhase.WAITING_APPROVAL })
            assertFalse("must not write while waiting", output.exists())
            if (recreatePending) {
                compose.activityRule.scenario.recreate()
                compose.waitUntil(45_000) {
                    compose.onAllNodes(preview).fetchSemanticsNodes().isEmpty() &&
                        phases().any { it.phase in setOf(LivePhase.CANCELLED, LivePhase.BLOCKED) }
                }
                assertFalse("The retired request must never enter execution", phases().any { it.phase == LivePhase.RUNNING })
                assertFalse("Recreation must not grant the old approval", output.exists())
                return
            }
            stage("deny-and-await-blocked")
            compose.onNodeWithText("Deny").performClick()
            val blocked = context.getString(R.string.live_workspace_blocked)
            compose.waitUntil(45_000) { compose.onAllNodesWithText(blocked).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText(blocked).assertIsDisplayed()
            assertTrue("native journal must record refusal", phases().any { it.phase == LivePhase.BLOCKED })
            assertFalse("denial must not enter execution", phases().any { it.phase == LivePhase.RUNNING })
            assertFalse("denial must not create a file", output.exists())
        } catch (failure: Throwable) {
            Log.e("EagleD2ApprovalStage", "background=$background recreate=$recreatePending mode=$sendMode " +
                "failedAt=${step.get()} noFile=${!output.exists()} providerEntered=${providerEntered.isCompleted}", failure)
            runCatching {
                val editor = compose.onAllNodes(hasText(prompt) and hasSetTextAction(), useUnmergedTree = true)
                    .fetchSemanticsNodes().size
                val bubble = compose.onAllNodes(hasText(prompt) and !hasSetTextAction(), useUnmergedTree = true)
                    .fetchSemanticsNodes().size
                Log.e("EagleApprovalProbe", "failed stage: reachedStopped=$reachedStoppedState " +
                    "providerEntered=${providerEntered.isCompleted} editorHasPrompt=$editor nonEditorPromptNodes=$bubble " +
                    "fileExists=${output.exists()}")
            }
            Log.e("EagleApprovalProbe", touches.summary())
            runCatching {
                val send = compose.onNodeWithContentDescription("Send").fetchSemanticsNode()
                Log.e("EagleApprovalProbe", "send node at failure: boundsInRoot=${send.boundsInRoot}")
            }
            throw failure
        } finally {
            allowToolProposal.cancel()
            Log.i("EagleApprovalProbe", "background=$background waitingWhileStopped=$waitingWhileStopped " +
                "modelCalls=${modelCalls.get()} dialogSeen=$dialogSeen " +
                "phases=${phases().map { it.phase.name }}")
            if (stopped) runCatching { compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED) }
            InstrumentationRegistry.getInstrumentation().runOnMainSync { touches.detach() }
            output.delete()
        }
    }
}
