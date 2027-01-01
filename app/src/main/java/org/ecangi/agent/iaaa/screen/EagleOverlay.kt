package org.ecangi.agent.iaaa.screen

import org.ecangi.agent.cleanv2.tr
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView

/**
 * The owner's control over every app: the Stop button (stops everything and shows it; tap again to resume).
 * Eagle has no voice or microphone; this button and its short notice are the whole overlay.
 */
class EagleOverlay(private val context: Context) {
    companion object {
        val STOP_LABEL: String get() = tr("أوقف Eagle الآن")
        val CHAT_LABEL: String get() = tr("افتح لوحة Eagle أو أغلقها")
        val STOPPED_LABEL: String get() = tr("Eagle متوقف — اضغط مطولاً على ▶ أو اكتب له «فعّل الخدمة»")
        private const val CHAT_COLOR = "#1565C0"
        /** The smallest size a finger finds without looking. */
        private const val BUTTON_DP = 48
        private const val CHAT_GAP_DP = 6
        private const val CHAT_TEXT = 18f
        private const val CHAT_ALPHA = 0.85f
    }

    private val main = Handler(Looper.getMainLooper())
    private val windows = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private var panel: LinearLayout? = null
    private var card: TextView? = null
    private var line: StopNoticeLine? = null
    private lateinit var stopButton: TextView
    private val stopListener: (Boolean) -> Unit = { stopped -> main.post { onStopChanged(stopped) } }
    private val density = context.resources.displayMetrics.density
    private fun dp(v: Int) = (v * density).toInt()

    /** Eagle shows its own Stop control inside its own app, so the overlay hides there. */
    fun ownAppInFront(front: Boolean) { panel?.visibility = if (front) View.GONE else View.VISIBLE }

    /** One small round button at the screen edge (drag to move) and a notice card that never takes touches. */
    fun show() {
        // STOP acts the instant the finger touches it, never on release; a second tap cannot undo it.
        stopButton = TextView(context).apply {
            text = "■"; textSize = 18f; gravity = Gravity.CENTER; setTextColor(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(dp(BUTTON_DP), dp(BUTTON_DP))
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL }
            alpha = 0.85f
            // A finger stops at the first touch, below; a screen reader or a switch presses without touching.
            setOnClickListener { OverlayStop.pressed(); onStopChanged(true) }
            setOnLongClickListener { OverlayStop.held(); true }
        }
        val layout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL; addView(chatButton()); addView(stopButton)
        }
        val params = overlayParams(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE).apply {
            gravity = Gravity.TOP or Gravity.END; x = dp(4); y = context.resources.displayMetrics.heightPixels * 55 / 100
        }
        val move = { runCatching { windows.updateViewLayout(layout, params) }; Unit }
        stopButton.setOnTouchListener(DragToMove(params, move,
            onDown = { if (ScreenPolicy.stopped.get()) false else { ScreenPolicy.stopAll(byOwner = true); true } },
            onLongPress = OverlayStop::held))
        val notice = TextView(context).apply {
            background = GradientDrawable().apply { setColor(Color.argb(225, 33, 33, 33)); cornerRadius = dp(12).toFloat() }
            setTextColor(Color.WHITE); textSize = 13f; maxLines = 8
            setPadding(dp(12), dp(8), dp(12), dp(8)); maxWidth = context.resources.displayMetrics.widthPixels * 7 / 10
            visibility = View.GONE
        }
        val cardParams = overlayParams(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE).apply { gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; y = dp(40) }
        runCatching { windows.addView(layout, params); panel = layout }
        runCatching { windows.addView(notice, cardParams); card = notice }
            .onSuccess { line = StopNoticeLine(notice).also { it.start() } }
        ScreenPolicy.addStopListener(stopListener)
        onStopChanged(ScreenPolicy.stopped.get())
    }

    fun remove() {
        ScreenPolicy.removeStopListener(stopListener)
        line?.end()
        panel?.let { runCatching { windows.removeView(it) } }
        card?.let { runCatching { windows.removeView(it) } }
        panel = null; card = null; line = null
    }

    /** Opens or closes the bottom panel (the owner's own design) over whatever app is open. */
    private fun chatButton() = TextView(context).apply {
        text = "💬"; contentDescription = CHAT_LABEL; textSize = CHAT_TEXT; gravity = Gravity.CENTER; alpha = CHAT_ALPHA
        layoutParams = LinearLayout.LayoutParams(dp(BUTTON_DP), dp(BUTTON_DP)).also { it.bottomMargin = dp(CHAT_GAP_DP) }
        background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.parseColor(CHAT_COLOR)) }
        setOnClickListener { EagleAccessibilityService.instance?.toggleDock() }
    }

    private fun overlayParams(flags: Int) = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, flags, PixelFormat.TRANSLUCENT)

    private fun onStopChanged(stopped: Boolean) {
        if (panel == null) return
        stopButton.text = if (stopped) "▶" else "■"
        stopButton.contentDescription = if (stopped) STOPPED_LABEL else STOP_LABEL
        (stopButton.background as? GradientDrawable)?.setColor(if (stopped) Color.rgb(117, 117, 117) else Color.rgb(198, 40, 40))
        line?.say()
    }
}
