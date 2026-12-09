package org.ecangi.agent.e2e

import android.app.Activity
import android.util.Log
import android.view.MotionEvent
import android.view.Window
import android.view.WindowInsets
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleCallback
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import org.ecangi.agent.cleanv2.CleanChatActivity
import org.junit.runner.Description
import org.junit.runner.notification.RunListener
import java.util.IdentityHashMap

/**
 * Opt-in CI observer only. Does not show/hide the keyboard, inject input, wait, or alter
 * the original test. Log the first actual chat-window touch before dispatch to the app.
 * The original test uses semantic text input/focus, followed by its first click on Send.
 */
class C6ImeProofListener : RunListener() {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val monitor get() = ActivityLifecycleMonitorRegistry.getInstance()
    private data class Installed(val original: Window.Callback, val wrapper: Window.Callback)
    private val installed = IdentityHashMap<Activity, Installed>()
    private var active = false

    private val callback = ActivityLifecycleCallback { activity, stage ->
        if (stage == Stage.RESUMED && activity is CleanChatActivity && !installed.containsKey(activity)) {
            val original = activity.window.callback
            val wrapper = object : Window.Callback by original {
                override fun dispatchTouchEvent(event: MotionEvent): Boolean {
                    if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                        val visible = activity.window.decorView.rootWindowInsets
                            ?.isVisible(WindowInsets.Type.ime()) == true
                        Log.i(TAG, "CHAT_TOUCH_DOWN imeVisible=$visible eventUptimeMs=${event.eventTime}")
                    }
                    return original.dispatchTouchEvent(event)
                }
            }
            installed[activity] = Installed(original, wrapper)
            activity.window.callback = wrapper
            Log.i(TAG, "ATTACHED")
        }
    }

    override fun testStarted(description: Description) {
        if (description.className != CLASS || description.methodName != METHOD) return
        active = true
        Log.i(TAG, "BEGIN")
        instrumentation.runOnMainSync {
            monitor.addLifecycleCallback(callback)
            monitor.getActivitiesInStage(Stage.RESUMED).toList().forEach { callback.onActivityLifecycleChanged(it, Stage.RESUMED) }
        }
    }

    override fun testFinished(description: Description) {
        if (!active || description.className != CLASS || description.methodName != METHOD) return
        try {
            instrumentation.runOnMainSync {
                monitor.removeLifecycleCallback(callback)
                installed.forEach { (activity, pair) ->
                    if (activity.window.callback === pair.wrapper) activity.window.callback = pair.original
                }
                installed.clear()
            }
        } finally {
            Log.i(TAG, "END")
            active = false
        }
    }

    companion object {
        private const val TAG = "C6ImeProof"
        private const val CLASS = "org.ecangi.agent.e2e.LiveWorkspaceAcceptanceTest"
        private const val METHOD = "refusingTheApprovalDoesNotCreateAFileOrShowVerified"
    }
}
