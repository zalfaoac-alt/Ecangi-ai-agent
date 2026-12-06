package org.ecangi.agent.e2e

import android.graphics.Rect
import android.os.Build
import android.os.SystemClock
import android.view.MotionEvent
import android.view.Window
import android.view.WindowInsets

/** Synthetic instrumentation only. Records dispatch metadata, never text or approval contents. */
internal class ApprovalTouchEvidence {
    @Volatile private var sendStarted = Long.MAX_VALUE
    private val events = mutableListOf<String>()
    private var window: Window? = null
    private var original: Window.Callback? = null
    private var wrapper: Window.Callback? = null

    fun markSend() {
        sendStarted = SystemClock.uptimeMillis()
        android.util.Log.i("EagleApprovalD1", "test Send interaction t=$sendStarted")
    }

    /** Called on the Activity thread; delegates the unmodified event exactly once. */
    fun attach(target: Window) {
        val prior = checkNotNull(target.callback)
        val listener = object : Window.Callback by prior {
            override fun dispatchTouchEvent(event: MotionEvent): Boolean {
                val capture = event.eventTime >= sendStarted && when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> true
                    else -> false
                }
                val sample = if (capture) describe(target, event) else null
                val consumed = prior.dispatchTouchEvent(event)
                if (sample != null) synchronized(events) {
                    if (events.size == 12) events.removeAt(0)
                    events += "$sample consumed=$consumed"
                }
                return consumed
            }
        }
        window = target
        original = prior
        wrapper = listener
        target.callback = listener
    }

    private fun describe(target: Window, event: MotionEvent): String {
        val decor = target.decorView
        val frame = Rect().also(decor::getWindowVisibleDisplayFrame)
        val imeBottom = if (Build.VERSION.SDK_INT >= 30)
            decor.rootWindowInsets?.getInsets(WindowInsets.Type.ime())?.bottom else null
        return "action=${MotionEvent.actionToString(event.actionMasked)} dt=${event.eventTime - sendStarted} " +
            "local=(${event.x.toInt()},${event.y.toInt()}) raw=(${event.rawX.toInt()},${event.rawY.toInt()}) " +
            "window=${decor.width}x${decor.height} visible=$frame imeBottom=$imeBottom"
    }

    fun summary(): String = synchronized(events) {
        "send-window events since click: " + if (events.isEmpty()) "none" else events.joinToString(" | ")
    }

    fun detach() {
        window?.let { target -> if (target.callback === wrapper) target.callback = original }
        window = null
        original = null
        wrapper = null
    }
}
