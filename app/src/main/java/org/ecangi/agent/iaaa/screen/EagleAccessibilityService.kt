package org.ecangi.agent.iaaa.screen

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Rect
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.ecangi.agent.iaaa.modules.ModuleRegistry
import kotlin.coroutines.resume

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
        private const val TAP_CALLBACK_TIMEOUT_MS = 2_000L
    }

    @Volatile var currentPackage: String = ""
        private set
    private val snapshot = mutableListOf<Pair<ScreenElement, AccessibilityNodeInfo>>()
    private var snapshotWindowId: Int? = null
    private var snapshotPackage = ""
    private var overlay: EagleOverlay? = null

    override fun onServiceConnected() {
        instance = this; org.ecangi.agent.iaaa.deepmemory.DeviceKey.init(this); org.ecangi.agent.iaaa.diag.Diagnostics.install(this)   // storage fails closed; crashes recorded
        // Turning Eagle on in Android Accessibility (behind Android's own warning) is the owner's consent
        // for screen control, so the Screen module is switched on with it; the owner can still turn it off.
        runCatching { ModuleRegistry.forApp(applicationContext).setEnabled(ScreenModule.ID, true, confirmed = true) }
        overlay = EagleOverlay(this).also { it.show() }
        org.ecangi.agent.cleanv2.FloatingMicOwnership.overlayConnected()
    }

    /** Called on the main thread by the chat's dictation. */
    fun pauseFloatingMic(paused: Boolean): Boolean = overlay?.pauseForDictation(paused) ?: false

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        event?.packageName?.toString()?.let { if (it.isNotBlank()) currentPackage = it }
    }

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        instance = null
        overlay?.remove()
        overlay = null
        super.onDestroy()
    }

    /** Visible elements of the active window, numbered from 1 (DroidRun Portal traversal, simplified). */
    @Synchronized fun readScreen(): List<ScreenElement> {
        snapshot.clear()
        snapshotWindowId = null
        snapshotPackage = ""
        val root = runCatching { rootInActiveWindow }.getOrNull() ?: return emptyList()
        val packageName = root.packageName?.toString()?.takeIf { it.isNotBlank() } ?: return emptyList()
        currentPackage = packageName
        if (ScreenPolicy.isBlockedPackage(packageName)) return emptyList()
        snapshotWindowId = root.windowId
        snapshotPackage = packageName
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

    internal suspend fun tap(target: ScreenElement): TapDispatch = withContext(Dispatchers.Main.immediate) {
        withTimeoutOrNull(TAP_CALLBACK_TIMEOUT_MS) {
            suspendCancellableCoroutine { continuation ->
                val callback = object : GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) {
                        if (continuation.isActive) continuation.resume(TapDispatch.COMPLETED)
                    }
                    override fun onCancelled(gestureDescription: GestureDescription?) {
                        if (continuation.isActive) continuation.resume(TapDispatch.UNCONFIRMED)
                    }
                }
                if (continuation.isActive) {
                    val failure = submitTap(target, callback)
                    if (failure != null && continuation.isActive) continuation.resume(failure)
                }
            }
        } ?: TapDispatch.UNCONFIRMED
    }

    @Synchronized
    private fun submitTap(target: ScreenElement, callback: GestureResultCallback): TapDispatch? {
        if (instance !== this || ScreenPolicy.stopped.get()) return TapDispatch.STALE_SCREEN
        val (element, node) = snapshot.getOrNull(target.index - 1) ?: return TapDispatch.STALE_SCREEN
        if (element !== target) return TapDispatch.STALE_SCREEN  // Another request replaced the snapshot.
        try {
            val root = rootInActiveWindow ?: return TapDispatch.STALE_SCREEN
            val packageName = root.packageName?.toString().orEmpty()
            if (packageName.isBlank() || packageName != snapshotPackage ||
                ScreenPolicy.isBlockedPackage(packageName) || root.windowId != snapshotWindowId ||
                !node.refresh() || !node.isVisibleToUser || !node.isEnabled) return TapDispatch.STALE_SCREEN
            val label = node.text?.toString().orEmpty().ifBlank { node.contentDescription?.toString().orEmpty() }
                .ifBlank { node.viewIdResourceName?.substringAfterLast('/').orEmpty() }
            val bounds = Rect().also { node.getBoundsInScreen(it) }
            val display = resources.displayMetrics
            if (target.centerX !in 0 until display.widthPixels || target.centerY !in 0 until display.heightPixels ||
                label != target.text || ScreenPolicy.isSensitive(label) ||
                bounds.left != target.left || bounds.top != target.top ||
                bounds.right != target.right || bounds.bottom != target.bottom ||
                ScreenPolicy.stopped.get()) return TapDispatch.STALE_SCREEN
        } catch (_: RuntimeException) {
            return TapDispatch.STALE_SCREEN  // Could not validate the current target; never dispatch.
        }
        // Consume these indices even when dispatch fails; no stale indexed retry.
        snapshot.clear()
        snapshotWindowId = null
        snapshotPackage = ""
        val path = Path().apply { moveTo(target.centerX.toFloat(), target.centerY.toFloat()) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 50)).build()
        return try {
            if (dispatchGesture(gesture, callback, null)) null else TapDispatch.REJECTED
        } catch (_: RuntimeException) {
            TapDispatch.UNCONFIRMED  // An exception is not proof there was no effect.
        }
    }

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
