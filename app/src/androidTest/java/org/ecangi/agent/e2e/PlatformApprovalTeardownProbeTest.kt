package org.ecangi.agent.e2e

import androidx.test.ext.junit.runners.AndroidJUnit4
import android.app.Activity
import android.app.Application
import android.os.Bundle
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction
import androidx.test.ext.junit.rules.ActivityScenarioRule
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
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Tests the actual composer dock and Android TTS adapter's muted admission path, not acoustic performance. */
@RunWith(AndroidJUnit4::class)
class PlatformApprovalTeardownProbeTest : InstrumentationBase() {
    @get:Rule(order = 2) val activityRule = ActivityScenarioRule(CleanChatActivity::class.java)
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()

    private fun <T> onActivity(block: (CleanChatActivity) -> T): T {
        var result: Result<T>? = null
        activityRule.scenario.onActivity { instance -> result = runCatching { block(instance) } }
        return checkNotNull(result).getOrThrow()
    }

    private fun find(node: AccessibilityNodeInfo?, predicate: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
        if (node == null) return null
        if (node.isVisibleToUser && node.packageName?.toString() == instrumentation.targetContext.packageName &&
            predicate(node)) return node
        for (i in 0 until node.childCount) {
            find(node.getChild(i), predicate)?.let { return it }
        }
        return null
    }

    private fun query(predicate: (AccessibilityNodeInfo) -> Boolean) =
        find(instrumentation.uiAutomation.rootInActiveWindow, predicate)

    private fun await(label: String, predicate: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo {
        val deadline = SystemClock.elapsedRealtime() + 45_000L
        while (SystemClock.elapsedRealtime() < deadline) {
            query(predicate)?.let { return it }
            Thread.sleep(50L)
        }
        throw AssertionError("platform accessibility did not expose: $label")
    }

    private fun text(value: String) = await(value) { it.text?.toString() == value }
    private fun described(value: String) = await(value) { it.contentDescription?.toString() == value }

    private fun checked(node: AccessibilityNodeInfo): Boolean {
        var target: AccessibilityNodeInfo? = node
        while (target != null && !target.isCheckable) target = target.parent
        return checkNotNull(target) { "Platform accessibility did not expose a switch state" }.isChecked
    }

    private fun click(node: AccessibilityNodeInfo) {
        var target: AccessibilityNodeInfo? = node
        while (target != null && !target.isClickable) target = target.parent
        check(target?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true) {
            "Platform accessibility click was not delivered"
        }
    }

    @Test fun realApprovalDialogOffersMuteWithoutApprovingDismissingOrWriting() {
        val activity = onActivity { it }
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
        val owner = onActivity { TtsManager(context) }
        val originalMute = onActivity { owner.outputMuted.value }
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
        var testFailure: Throwable? = null
        try {
            onActivity {
                if (originalMute) owner.toggleOutputMuted()
                trace("normalized-muted=${owner.outputMuted.value} original=$originalMute")
            }
            val editor = await("chat editor") { node ->
                node.isEditable && node.actionList.contains(AccessibilityAction.ACTION_SET_TEXT)
            }
            val insert = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, prompt)
            }
            check(editor.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, insert))
            click(described(context.getString(R.string.eagle_chat_send)))
            val title = "Approve saving a file?"
            text(title)
            assertFalse("no write before a decision", output.exists())
            val mute = described(context.getString(R.string.eagle_mute_output))
            assertFalse("approval switch starts unmuted", checked(mute))
            trace("approval-displayed")
            if (pressMute) {
                trace("mute-click-begin")
                click(mute)
                val nowMuted = described(context.getString(R.string.eagle_unmute_output))
                assertEquals(true, checked(nowMuted))
            } else {
                assertFalse("control leaves approval switch unmuted", checked(mute))
            }
            onActivity {
                assertEquals(pressMute, owner.outputMuted.value)
                trace("approval-muted=${owner.outputMuted.value}")
            }
            text(filename)
            text("Approve")
            assertFalse("mute is not approval", output.exists())

            trace("deny-click-begin")
            click(text("Deny"))
            trace("deny-click-returned")
            text(context.getString(R.string.live_workspace_blocked))
            trace("deny-blocked-observed")
            assertEquals(null, query { it.text?.toString() == title })
            trace("approval-card-absent")
            assertEquals(null, query { it.text?.toString() == context.getString(R.string.live_workspace_verified) })
            assertFalse("denial never writes", output.exists())
            assertEquals(pressMute, checked(described(context.getString(
                if (pressMute) R.string.eagle_unmute_output else R.string.eagle_mute_output
            ))))
        } catch (failure: Throwable) {
            testFailure = failure
            FirstFailureEvidence.record("test-body:$mode", failure)
            Log.e("EagleMuteApprovalProbe", "platform modelCalls=${calls.get()} fileExists=${output.exists()}")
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
                onActivity {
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

}
