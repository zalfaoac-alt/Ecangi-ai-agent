package org.ecangi.agent.e2e

import android.app.Activity
import android.content.Context
import android.util.Log
import android.view.Choreographer
import android.view.MotionEvent
import android.view.Window
import android.view.WindowInsets
import android.view.inputmethod.InputMethodManager
import androidx.core.view.WindowInsetsControllerCompat
import androidx.test.espresso.IdlingRegistry
import androidx.test.espresso.IdlingResource
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleCallback
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import org.ecangi.agent.cleanv2.CleanChatActivity
import org.junit.runner.Description
import org.junit.runner.notification.RunListener
import java.util.IdentityHashMap

/**
 * Opt-in test-only IME precondition and observer, used by exactly one CI test.
 * Request show once, only after the editor is focused and served by the IME.
 * Use existing Espresso/Compose synchronization: no sleep, new timeout or click injection.
 * Preserve the original test and its 10 s settle / 45 s approval waits.
 */
class C6ImeProofListener : RunListener() {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val monitor get() = ActivityLifecycleMonitorRegistry.getInstance()
    private data class Installed(
        val original: Window.Callback,
        val wrapper: Window.Callback,
        val frame: Choreographer.FrameCallback
    )
    private val installed = IdentityHashMap<Activity, Installed>()
    @Volatile private var active = false
    private var requested = false
    private var touched = false

    private class ImeReady : IdlingResource {
        @Volatile private var busy = false
        @Volatile private var idleCallback: IdlingResource.ResourceCallback? = null
        override fun getName() = "C6ImePrecondition"
        override fun isIdleNow() = !busy
        override fun registerIdleTransitionCallback(callback: IdlingResource.ResourceCallback) {
            idleCallback = callback
        }
        fun waiting() { busy = true }
        fun ready() {
            if (busy) {
                busy = false
                idleCallback?.onTransitionToIdle()
            }
        }
    }
    private val imeReady = ImeReady()

    private val callback = ActivityLifecycleCallback { activity, stage ->
        if (stage == Stage.RESUMED && activity is CleanChatActivity && !installed.containsKey(activity)) {
            val original = activity.window.callback
            val wrapper = object : Window.Callback by original {
                override fun dispatchTouchEvent(event: MotionEvent): Boolean {
                    if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                        touched = true
                        val visible = activity.window.decorView.rootWindowInsets
                            ?.isVisible(WindowInsets.Type.ime()) == true
                        Log.i(TAG, "CHAT_TOUCH_DOWN imeVisible=$visible eventUptimeMs=${event.eventTime}")
                    }
                    return original.dispatchTouchEvent(event)
                }
            }
            val choreographer = Choreographer.getInstance()
            val imm = activity.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
            val frame = object : Choreographer.FrameCallback {
                override fun doFrame(frameTimeNanos: Long) {
                    if (!active || touched || !installed.containsKey(activity)) return
                    val focused = activity.currentFocus
                    if (!requested && focused != null && focused.hasWindowFocus() &&
                        focused.onCheckIsTextEditor() && imm.isActive(focused)) {
                        requested = true
                        imeReady.waiting()
                        Log.i(TAG, "PRECONDITION_SHOW_REQUEST")
                        WindowInsetsControllerCompat(activity.window, focused).show(WindowInsets.Type.ime())
                    }
                    if (requested && activity.window.decorView.rootWindowInsets
                            ?.isVisible(WindowInsets.Type.ime()) == true) {
                        Log.i(TAG, "PRECONDITION_INSETS_VISIBLE")
                        imeReady.ready()
                        return
                    }
                    choreographer.postFrameCallback(this)
                }
            }
            installed[activity] = Installed(original, wrapper, frame)
            activity.window.callback = wrapper
            Log.i(TAG, "ATTACHED")
            choreographer.postFrameCallback(frame)
        }
    }

    override fun testStarted(description: Description) {
        if (description.className != CLASS || description.methodName != METHOD) return
        active = true
        requested = false
        touched = false
        Log.i(TAG, "BEGIN")
        IdlingRegistry.getInstance().register(imeReady)
        instrumentation.runOnMainSync {
            monitor.addLifecycleCallback(callback)
            monitor.getActivitiesInStage(Stage.RESUMED).toList().forEach { callback.onActivityLifecycleChanged(it, Stage.RESUMED) }
        }
    }

    override fun testFinished(description: Description) {
        if (!active || description.className != CLASS || description.methodName != METHOD) return
        try {
            active = false
            instrumentation.runOnMainSync {
                monitor.removeLifecycleCallback(callback)
                installed.forEach { (activity, pair) ->
                    Choreographer.getInstance().removeFrameCallback(pair.frame)
                    if (activity.window.callback === pair.wrapper) activity.window.callback = pair.original
                }
                installed.clear()
                imeReady.ready()
            }
        } finally {
            IdlingRegistry.getInstance().unregister(imeReady)
            Log.i(TAG, "END")
        }
    }

    companion object {
        private const val TAG = "C6ImeProof"
        private const val CLASS = "org.ecangi.agent.e2e.LiveWorkspaceAcceptanceTest"
        private const val METHOD = "refusingTheApprovalDoesNotCreateAFileOrShowVerified"
    }
}
