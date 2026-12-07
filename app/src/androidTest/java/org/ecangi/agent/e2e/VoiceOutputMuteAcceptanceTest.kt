package org.ecangi.agent.e2e

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import android.app.Activity
import android.app.Application
import android.os.Bundle
import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import org.ecangi.agent.R
import org.ecangi.agent.cleanv2.CleanChatActivity
import org.ecangi.agent.iaaa.LLMProvider
import org.ecangi.agent.iaaa.ModelProviderFactory
import org.ecangi.agent.iaaa.ModelTurn
import org.ecangi.agent.iaaa.NativeToolCall
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import org.ecangi.agent.cleanv2.TtsManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Tests the actual composer dock and Android TTS adapter's muted admission path, not acoustic performance. */
@RunWith(AndroidJUnit4::class)
class VoiceOutputMuteAcceptanceTest : InstrumentationBase() {
    @get:Rule(order = 2) val compose = createAndroidComposeRule<CleanChatActivity>()
    private fun muteControl() = compose.onNodeWithTag("eagle-dock-mute")

    @Test fun realApprovalDialogOffersMuteWithoutApprovingDismissingOrWriting() {
        val activity = compose.activity
        val context = activity.applicationContext
        val mode = InstrumentationRegistry.getArguments().getString("eagleTeardownMode") ?: "mute"
        check(mode == "mute" || mode == "control")
        val pressMute = mode == "mute"
        fun trace(stage: String) { Log.i("EagleTeardownD1", "mode=$mode stage=$stage") }
        val lifecycle = object : Application.ActivityLifecycleCallbacks {
            override fun onActivityCreated(a: Activity, s: Bundle?) = Unit
            override fun onActivityStarted(a: Activity) = Unit
            override fun onActivityResumed(a: Activity) = Unit
            override fun onActivityPaused(a: Activity) { if (a === activity) trace("activity-paused") }
            override fun onActivityStopped(a: Activity) { if (a === activity) trace("activity-stopped") }
            override fun onActivitySaveInstanceState(a: Activity, s: Bundle) = Unit
            override fun onActivityPreDestroyed(a: Activity) { if (a === activity) trace("activity-pre-destroy") }
            override fun onActivityDestroyed(a: Activity) { if (a === activity) trace("activity-destroyed") }
            override fun onActivityPostDestroyed(a: Activity) {
                if (a === activity) {
                    trace("activity-post-destroy")
                    activity.application.unregisterActivityLifecycleCallbacks(this)
                }
            }
        }
        activity.application.registerActivityLifecycleCallbacks(lifecycle)
        trace("fixture-start")
        val filename = "mute-approval-${UUID.randomUUID()}.txt"
        val output = File(context.filesDir, "agent_outputs/$filename")
        val calls = AtomicInteger()
        val prompt = "Save the draft inside Eagle."
        val owner = compose.runOnIdle { TtsManager(context) }
        val originalMute = compose.runOnIdle { owner.outputMuted.value }
        useFake(FakeModelProvider.Mode.ENVELOPE_CHAT)
        ModelProviderFactory.modelOverride = { object : LLMProvider {
            override suspend fun complete(messages: JSONArray, tools: JSONArray, toolChoice: String): ModelTurn {
                if (calls.getAndIncrement() != 0) {
                    return ModelTurn("""{"mode":"chat","answer":"The local action was declined.","citations":[]}""")
                }
                val args = JSONObject().put("filename", filename).put("content", "Local mute approval fixture.")
                return ModelTurn(null, listOf(NativeToolCall("mute-test-save", "save_to_file", args.toString())))
            }
        } }
        fun awaitText(text: String) =
            compose.waitUntil(45_000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
        var testFailure: Throwable? = null
        try {
            compose.runOnIdle {
                if (originalMute) owner.toggleOutputMuted()
                trace("normalized-muted=${owner.outputMuted.value} original=$originalMute")
            }
            compose.onNodeWithText("Message Eagle...").performTextInput(prompt)
            compose.onNodeWithContentDescription("Send").performClick()
            val title = "Approve saving a file?"
            awaitText(title)
            assertFalse("no write before a decision", output.exists())
            val mute = compose.onNode(hasTestTag("eagle-approval-output-mute") and hasAnyAncestor(isDialog()))
            mute.assertIsDisplayed().assertIsOff()
            trace("approval-displayed")
            if (pressMute) {
                trace("mute-click-begin")
                mute.performClick()
                mute.assertIsOn()
            } else {
                mute.assertIsOff()
            }
            compose.runOnIdle {
                assertEquals(pressMute, owner.outputMuted.value)
                trace("approval-muted=${owner.outputMuted.value}")
            }
            compose.onNodeWithText(filename).assertIsDisplayed()
            compose.onNodeWithText("Approve").assertIsDisplayed()
            assertFalse("mute is not approval", output.exists())

            trace("deny-click-begin")
            compose.onNodeWithText("Deny").performClick()
            trace("deny-click-returned")
            awaitText(context.getString(R.string.live_workspace_blocked))
            trace("deny-blocked-observed")
            compose.onNodeWithText(title).assertDoesNotExist()
            trace("approval-card-absent")
            compose.onNodeWithText(context.getString(R.string.live_workspace_verified)).assertDoesNotExist()
            assertFalse("denial never writes", output.exists())
            if (pressMute) muteControl().assertIsOn() else muteControl().assertIsOff()
        } catch (failure: Throwable) {
            testFailure = failure
            FirstFailureEvidence.record("test-body:$mode", failure)
            runCatching {
                val editor = compose.onAllNodes(hasText(prompt) and hasSetTextAction(), useUnmergedTree = true)
                    .fetchSemanticsNodes().size
                val bubble = compose.onAllNodes(hasText(prompt) and !hasSetTextAction(), useUnmergedTree = true)
                    .fetchSemanticsNodes().size
                android.util.Log.e("EagleMuteApprovalProbe", "modelCalls=${calls.get()} " +
                    "editorHasPrompt=$editor nonEditorPromptNodes=$bubble fileExists=${output.exists()}")
            }
            throw failure
        } finally {
            trace("test-finally-enter")
            var cleanupFailure: Throwable? = null
            fun recordCleanup(phase: String, failure: Throwable) {
                FirstFailureEvidence.record("$phase:$mode", failure)
                val prior = testFailure ?: cleanupFailure
                if (prior == null) cleanupFailure = failure
                else if (prior !== failure) prior.addSuppressed(failure)
            }
            try {
                compose.runOnIdle {
                    trace("restore-begin muted=${owner.outputMuted.value}")
                    if (owner.outputMuted.value != originalMute) owner.toggleOutputMuted()
                    trace("restore-end muted=${owner.outputMuted.value}")
                    trace("extra-tts-shutdown-begin")
                    owner.shutdown()
                    trace("extra-tts-shutdown-end")
                }
                trace("extra-tts-cleanup-returned")
            } catch (cleanup: Throwable) {
                recordCleanup("audio-cleanup", cleanup)
            }
            try {
                val wasWritten = output.exists()
                trace("before-fixture-cleanup fileExists=$wasWritten")
                if (wasWritten) {
                    recordCleanup("no-write-assertion", AssertionError("denied fixture wrote a file before cleanup"))
                }
                output.delete()
            } catch (cleanup: Throwable) {
                recordCleanup("file-cleanup", cleanup)
            }
            trace("test-finally-exit")
            cleanupFailure?.let { throw it }
        }
    }

    @Test fun muteIsSharedBySpeechOwnersAndSurvivesActivityRecreationWithoutReplaying() {
        lateinit var alternateOwner: TtsManager
        var originallyMuted = false
        var started = 0
        val completions = mutableListOf<Boolean>()
        compose.runOnIdle {
            alternateOwner = TtsManager(compose.activity.applicationContext)
            originallyMuted = alternateOwner.outputMuted.value
        }
        try {
            if (!originallyMuted) muteControl().assertIsOff().performClick()
            muteControl().assertIsOn()
            compose.runOnIdle {
                assertTrue(alternateOwner.outputMuted.value)
                alternateOwner.speak("A silent test utterance.", onStart = { started++ }) { completions += it }
                assertEquals(0, started)
                assertEquals(listOf(false), completions)
            }
            compose.activityRule.scenario.recreate()
            compose.waitForIdle()
            muteControl().assertIsOn().performClick()
            muteControl().assertIsOff()
            compose.runOnIdle {
                assertFalse(alternateOwner.outputMuted.value)
                assertEquals(0, started)
                assertEquals(listOf(false), completions)
            }
        } finally {
            compose.runOnIdle {
                if (alternateOwner.outputMuted.value != originallyMuted) alternateOwner.toggleOutputMuted()
                alternateOwner.shutdown()
            }
        }
    }
}
