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
class DragToMove(private val params: WindowManager.LayoutParams, private val moved: () -> Unit) : View.OnTouchListener {
    companion object {
        const val SLOP_PX = 18f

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

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouch(view: View, event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                startX = params.x; startY = params.y; downX = event.rawX; downY = event.rawY; dragging = false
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
            MotionEvent.ACTION_UP -> if (!dragging) view.performClick()
        }
        return true
    }
}
