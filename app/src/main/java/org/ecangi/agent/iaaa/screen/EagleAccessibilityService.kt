package org.ecangi.agent.iaaa.screen

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Rect
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import org.ecangi.agent.iaaa.modules.ModuleRegistry

/**
 * Eagle's eyes and hands on other apps. The traversal (visible, sized, depth-guarded, cycle-guarded) and
 * the gesture code are adapted from DroidRun Portal's last MIT release (github.com/droidrun/droidrun-portal,
 * commit d5349c2, MIT licence, Copyright (c) 2025 Niels Schmidt).
 * While the service runs, EagleOverlay shows the Stop button (stops everything at once) and the floating microphone.
 */
class EagleAccessibilityService : AccessibilityService() {
    companion object {
        @Volatile var instance: EagleAccessibilityService? = null
            private set
        private const val MIN_SIZE = 5
        private const val MAX_DEPTH = 60
    }

    @Volatile var currentPackage: String = ""
        private set
    private val snapshot = mutableListOf<Pair<ScreenElement, AccessibilityNodeInfo>>()
    private var overlay: EagleOverlay? = null
    private val ownerControlListener: (Boolean) -> Unit = { android.os.Handler(mainLooper).post { refreshOwnerControls() } }

    override fun onServiceConnected() {
        instance = this; org.ecangi.agent.iaaa.deepmemory.DeviceKey.init(this); org.ecangi.agent.iaaa.diag.Diagnostics.install(this)   // storage fails closed; crashes recorded
        // Turning Eagle on in Android Accessibility (behind Android's own warning) is the owner's consent
        // for screen control, so the Screen module is switched on with it; the owner can still turn it off.
        runCatching { ModuleRegistry.forApp(applicationContext).setEnabled(ScreenModule.ID, true, confirmed = true) }
        ScreenPolicy.attach(this)
        ScreenPolicy.addStopListener(ownerControlListener)
        refreshOwnerControls()
    }

    /** Prefer notification controls; retain the safety overlay if notifications are unavailable. */
    internal fun refreshOwnerControls() {
        if (EagleOwnerControlReceiver.publish(this)) {
            overlay?.remove(); overlay = null
        } else if (overlay == null) overlay = EagleOverlay(this).also { it.show() }
    }

    /** Called on the main thread by the chat's dictation. */
    fun pauseFloatingMic(paused: Boolean): Boolean = overlay?.pauseForDictation(paused) ?: false

    internal fun afterFloatingMicReleased(ready: () -> Unit) { overlay?.afterMicReleased(ready) ?: ready() }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        event?.packageName?.toString()?.let { if (it.isNotBlank()) currentPackage = it }
    }

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        instance = null
        ScreenPolicy.removeStopListener(ownerControlListener)
        EagleOwnerControlReceiver.cancel(this)
        overlay?.remove()
        overlay = null
        super.onDestroy()
    }

    /** Visible elements of the active window, numbered from 1 (DroidRun Portal traversal, simplified). */
    @Synchronized fun readScreen(): List<ScreenElement> {
        snapshot.clear()
        val root = runCatching { rootInActiveWindow }.getOrNull() ?: return emptyList()
        root.packageName?.toString()?.let { currentPackage = it }
        val screen = Rect(0, 0, resources.displayMetrics.widthPixels, resources.displayMetrics.heightPixels)
        collect(root, screen, 0, mutableSetOf())
        return snapshot.map { it.first }
    }

    private fun collect(node: AccessibilityNodeInfo, screen: Rect, depth: Int, path: MutableSet<Int>) {
        if (depth > MAX_DEPTH) return
        val rect = Rect().also { node.getBoundsInScreen(it) }
        val key = System.identityHashCode(node) xor rect.hashCode()
        if (!path.add(key)) return
        try {
            val visible = Rect.intersects(rect, screen) && rect.width() > MIN_SIZE && rect.height() > MIN_SIZE
            val text = node.text?.toString().orEmpty().ifBlank { node.contentDescription?.toString().orEmpty() }
            val useful = node.isClickable || node.isEditable || node.isScrollable || text.isNotBlank()
            if (visible && useful && node.isVisibleToUser) {
                val element = ScreenElement(snapshot.size + 1, text.ifBlank { node.viewIdResourceName?.substringAfterLast('/').orEmpty() },
                    node.className?.toString()?.substringAfterLast('.').orEmpty(), rect.left, rect.top, rect.right, rect.bottom,
                    node.isClickable, node.isEditable, node.isScrollable)
                @Suppress("DEPRECATION")
                snapshot += element to AccessibilityNodeInfo.obtain(node)
            }
            for (i in 0 until node.childCount) node.getChild(i)?.let { collect(it, screen, depth + 1, path) }
        } finally {
            path.remove(key)
        }
    }

    @Synchronized fun element(index: Int): ScreenElement? = snapshot.getOrNull(index - 1)?.first

    fun tap(x: Int, y: Int): Boolean = gesture(Path().apply { moveTo(x.toFloat(), y.toFloat()) }, 50)

    fun swipe(x1: Int, y1: Int, x2: Int, y2: Int): Boolean =
        gesture(Path().apply { moveTo(x1.toFloat(), y1.toFloat()); lineTo(x2.toFloat(), y2.toFloat()) }, 300)

    private fun gesture(path: Path, durationMs: Long): Boolean = runCatching {
        dispatchGesture(GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, durationMs)).build(), null, null)
    }.getOrDefault(false)

    @Synchronized fun type(index: Int, value: String): Boolean {
        val node = snapshot.getOrNull(index - 1)?.second ?: return false
        val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value) }
        return runCatching { node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args) }.getOrDefault(false)
    }

    fun global(action: Int): Boolean = runCatching { performGlobalAction(action) }.getOrDefault(false)
}
