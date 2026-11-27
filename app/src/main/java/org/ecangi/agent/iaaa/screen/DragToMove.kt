package org.ecangi.agent.iaaa.screen

import android.annotation.SuppressLint
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import kotlin.math.abs

/**
 * Lets the owner drag Eagle's floating buttons anywhere along the screen; a touch that barely moves is a tap.
 * The window is anchored to the END edge, so moving the finger left increases x.
 */
class DragToMove(
    private val params: WindowManager.LayoutParams,
    private val moved: () -> Unit,
    /** Acts the moment the finger lands (STOP); returns true when the touch is used up by it. */
    private val onDown: (() -> Boolean)? = null,
    /** A still press held at least [LONG_PRESS_MS] (Resume after a stop). */
    private val onLongPress: (() -> Unit)? = null
) : View.OnTouchListener {
    companion object {
        const val SLOP_PX = 18f
        const val LONG_PRESS_MS = 600L

        /** New offset from the anchored edge; end-anchored windows move opposite to the finger on x. */
        fun next(start: Int, delta: Float, endAnchored: Boolean): Int =
            (if (endAnchored) start - delta else start + delta).toInt().coerceAtLeast(0)

        fun isTap(dx: Float, dy: Float): Boolean = abs(dx) < SLOP_PX && abs(dy) < SLOP_PX
    }

    private var startX = 0
    private var startY = 0
    private var downX = 0f
    private var downY = 0f
    private var dragging = false
    private var consumed = false
    private var downAt = 0L

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouch(view: View, event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                startX = params.x; startY = params.y; downX = event.rawX; downY = event.rawY; dragging = false
                downAt = event.eventTime
                consumed = onDown?.invoke() == true
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = event.rawX - downX
                val dy = event.rawY - downY
                if (!dragging && !isTap(dx, dy)) dragging = true
                if (dragging) {
                    params.x = next(startX, dx, endAnchored = true)
                    params.y = next(startY, dy, endAnchored = false)
                    moved()
                }
            }
            MotionEvent.ACTION_UP -> if (!dragging && !consumed) {
                val long = onLongPress != null && event.eventTime - downAt >= LONG_PRESS_MS
                if (long) onLongPress?.invoke() else view.performClick()
            }
        }
        return true
    }
}
