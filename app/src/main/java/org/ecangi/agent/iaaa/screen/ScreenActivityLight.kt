package org.ecangi.agent.iaaa.screen

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import org.ecangi.agent.R

/** Transparently indicates work on the foreground app without receiving touches or creating new permissions. */
internal class ScreenActivityLight(private val context: Context) {
    companion object {
        internal const val WINDOW_FLAGS = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
    }
    private val signal = ScreenActivitySignal()
    private val main = Handler(Looper.getMainLooper())
    private val windows = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private var view: View? = null
    @Volatile private var closed = false
    private val stopListener: (Boolean) -> Unit = { stopped ->
        if (stopped) { signal.clear(); refresh() }
    }
    private val draw = Runnable { render() }

    init { ScreenPolicy.addStopListener(stopListener) }

    fun begin(app: String, op: ScreenActivitySignal.Operation): ScreenActivitySignal.Lease? {
        if (closed || ScreenPolicy.stopped.get() || app.isBlank() ||
            app == context.packageName || ScreenPolicy.isBlockedPackage(app)) return null
        return signal.begin(app, op, SystemClock.uptimeMillis()).also { refresh() }
    }

    fun finish(lease: ScreenActivitySignal.Lease?) {
        if (lease != null) {
            signal.finish(lease, SystemClock.uptimeMillis())
            refresh()
        }
    }

    fun abandon(lease: ScreenActivitySignal.Lease?) {
        lease ?: return
        signal.abandon(lease)
        refresh()
    }

    fun windowChanged(app: String) { signal.onWindow(app); refresh() }

    /** The actual foreground package is checked by the service on window transitions. */
    fun observing(): Boolean = signal.state(SystemClock.uptimeMillis()) != null

    fun remove() {
        closed = true
        ScreenPolicy.removeStopListener(stopListener)
        signal.clear()
        refresh()
    }

    private fun refresh() { main.removeCallbacks(draw); main.post(draw) }

    private fun render() {
        val now = SystemClock.uptimeMillis()
        val state = if (!closed && !ScreenPolicy.stopped.get()) signal.state(now) else null
        if (state == null) {
            view?.let { runCatching { windows.removeView(it) } }
            view = null
            return
        }
        val active = state.phase == ScreenActivitySignal.Phase.ACTIVE
        val light = view ?: View(context).also { fresh ->
            val density = context.resources.displayMetrics.density
            val size = (18 * density).toInt().coerceAtLeast(1)
            val params = WindowManager.LayoutParams(size, size, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WINDOW_FLAGS, PixelFormat.TRANSLUCENT).apply {
                gravity = Gravity.TOP or Gravity.END
                x = (14 * density).toInt()
                y = (38 * density).toInt()
            }
            if (runCatching { windows.addView(fresh, params) }.isFailure) return
            view = fresh
        }
        light.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(if (active) Color.rgb(0, 213, 255) else Color.rgb(44, 93, 123))
            setStroke(2, Color.WHITE)
        }
        light.contentDescription = context.getString(if (!active) R.string.eagle_screen_activity_recent else when (state.operation) {
            ScreenActivitySignal.Operation.READ -> R.string.eagle_screen_activity_read
            ScreenActivitySignal.Operation.TAP -> R.string.eagle_screen_activity_tap
            ScreenActivitySignal.Operation.TYPE -> R.string.eagle_screen_activity_type
            ScreenActivitySignal.Operation.SWIPE -> R.string.eagle_screen_activity_swipe
        })
        main.postDelayed(draw, (state.expiresAt - now).coerceAtLeast(1))
    }
}
