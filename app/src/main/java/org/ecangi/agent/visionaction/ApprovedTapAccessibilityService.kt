package org.ecangi.agent.visionaction

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import java.lang.ref.WeakReference
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Explicitly enabled by the user in Android accessibility settings.
 * Only a single, user-approved, bounded tap can be dispatched.
 * This service never inspects window content, types, scrolls, or captures the screen.
 */
class ApprovedTapAccessibilityService : AccessibilityService() {
    companion object {
        private var active = WeakReference<ApprovedTapAccessibilityService>(null)
        fun available(): Boolean = active.get() != null

        fun tapOnce(x: Int, y: Int, screenWidth: Int, screenHeight: Int,
                    approval: VisionActionProtocol, callback: (Boolean) -> Unit) {
            val service = active.get()
            if (service == null || approval.stage != VisionStage.APPROVED ||
                x < 0 || y < 0 || screenWidth <= 0 || screenHeight <= 0 ||
                x >= screenWidth || y >= screenHeight) {
                callback(false)
                return
            }
            approval.beginDispatch()
            val path = Path().apply { moveTo(x.toFloat(), y.toFloat()) }
            val gesture = GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(path, 0, 80))
                .build()
            val completed = AtomicBoolean(false)
            val dispatched = service.dispatchGesture(gesture,
                object : GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) {
                        if (completed.compareAndSet(false, true)) {
                            approval.executed(true)
                            callback(true)
                        }
                    }
                    override fun onCancelled(gestureDescription: GestureDescription?) {
                        if (completed.compareAndSet(false, true)) {
                            approval.executed(false)
                            callback(false)
                        }
                    }
                }, Handler(Looper.getMainLooper()))
            if (!dispatched && completed.compareAndSet(false, true)) {
                approval.executed(false)
                callback(false)
            }
        }
    }

    override fun onServiceConnected() { super.onServiceConnected(); active = WeakReference(this) }
    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() = Unit
    override fun onDestroy() { active.clear(); super.onDestroy() }
}
