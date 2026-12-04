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
        private const val MAX_TARGETS = 120
        private const val MAX_VISITED = 1_000
    }

    @Volatile var currentPackage: String = ""
        private set
    private val snapshot = mutableListOf<AccessibilityNodeInfo>()
    private val screenGuard = ScreenSnapshotGuard()
    internal data class ScreenRead(val id: String, val packageName: String, val elements: List<ScreenElement>, val truncated: Boolean)
    private class Budget(var seen: Int = 0, var truncated: Boolean = false)
    private var overlay: EagleOverlay? = null
    private val stopVersion = java.util.concurrent.atomic.AtomicLong()
    private var readStopVersion = 0L
    private val ownerControlListener: (Boolean) -> Unit = { stopped ->
        if (stopped) stopVersion.incrementAndGet()
        android.os.Handler(mainLooper).post { refreshOwnerControls() }
    }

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

    @Synchronized override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        event?.packageName?.toString()?.let { if (it.isNotBlank()) currentPackage = it }
        when (event?.eventType) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED, AccessibilityEvent.TYPE_WINDOWS_CHANGED,
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED, AccessibilityEvent.TYPE_VIEW_SCROLLED,
            AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED, AccessibilityEvent.TYPE_VIEW_CLICKED -> clearSnapshot()
        }
    }

    private fun clearSnapshot() {
        screenGuard.invalidate()
        @Suppress("DEPRECATION")
        snapshot.forEach { it.recycle() }
        snapshot.clear()
    }

    @Synchronized override fun onInterrupt() { clearSnapshot() }

    override fun onDestroy() {
        instance = null
        synchronized(this) { clearSnapshot() }
        ScreenPolicy.removeStopListener(ownerControlListener)
        EagleOwnerControlReceiver.cancel(this)
        overlay?.remove()
        overlay = null
        super.onDestroy()
    }

    /** Visible elements of the active window, numbered from 1 (DroidRun Portal traversal, simplified). */
    @Synchronized internal fun readScreen(): ScreenRead? {
        clearSnapshot()
        if (ScreenPolicy.stopped.get()) return null
        val root = runCatching { rootInActiveWindow }.getOrNull() ?: return null
        val window = windowOf(root) ?: return null
        currentPackage = window.packageName
        if (ScreenPolicy.isBlockedPackage(window.packageName)) return null
        val screen = Rect(0, 0, resources.displayMetrics.widthPixels, resources.displayMetrics.heightPixels)
        val targets = mutableListOf<ScreenSnapshotGuard.Target>()
        val budget = Budget()
        readStopVersion = stopVersion.get()
        collect(root, window, screen, 0, mutableSetOf(), targets, budget)
        if (activeWindow() != window || ScreenPolicy.stopped.get() || readStopVersion != stopVersion.get()) {
            clearSnapshot(); return null
        }
        return ScreenRead(screenGuard.replace(window, targets), window.packageName, targets.map { it.element }, budget.truncated)
    }

    private fun windowOf(node: AccessibilityNodeInfo): ScreenSnapshotGuard.Window? =
        node.packageName?.toString()?.takeIf { it.isNotBlank() && node.windowId >= 0 }
            ?.let { ScreenSnapshotGuard.Window(it, node.windowId) }

    private fun activeWindow() = runCatching { rootInActiveWindow?.let(::windowOf) }.getOrNull()

    private fun target(node: AccessibilityNodeInfo, index: Int): ScreenSnapshotGuard.Target? {
        val w = windowOf(node) ?: return null
        if (!node.isVisibleToUser || node.isPassword) return null
        val rect = Rect().also(node::getBoundsInScreen)
        val content = node.text?.toString()
        val desc = node.contentDescription?.toString()
        val resource = node.viewIdResourceName
        val label = content.orEmpty().ifBlank { desc.orEmpty() }.ifBlank { resource?.substringAfterLast('/').orEmpty() }
        val e = ScreenElement(index, label, node.className?.toString()?.substringAfterLast('.').orEmpty(),
            rect.left, rect.top, rect.right, rect.bottom, node.isClickable, node.isEditable, node.isScrollable)
        return ScreenSnapshotGuard.Target(e, w.packageName, w.windowId, resource, content, desc, node.isEnabled, node.isPassword)
    }

    private fun collect(node: AccessibilityNodeInfo, window: ScreenSnapshotGuard.Window, screen: Rect, depth: Int,
        path: MutableSet<Int>, targets: MutableList<ScreenSnapshotGuard.Target>, budget: Budget) {
        if (depth > MAX_DEPTH || targets.size >= MAX_TARGETS || budget.seen >= MAX_VISITED) { budget.truncated = true; return }
        budget.seen++
        if (windowOf(node) != window || node.isPassword || !path.add(System.identityHashCode(node))) return
        try {
            val item = target(node, targets.size + 1)
            val e = item?.element
            if (item != null && e != null && (e.clickable || e.editable || e.scrollable || e.text.isNotBlank())) {
                val rect = Rect(e.left, e.top, e.right, e.bottom)
                if (Rect.intersects(rect, screen) && rect.width() > MIN_SIZE && rect.height() > MIN_SIZE) {
                    @Suppress("DEPRECATION")
                    snapshot += AccessibilityNodeInfo.obtain(node)
                    targets += item
                }
            }
            for (i in 0 until node.childCount) {
                if (targets.size >= MAX_TARGETS || budget.seen >= MAX_VISITED) { budget.truncated = true; break }
                node.getChild(i)?.let { collect(it, window, screen, depth + 1, path, targets, budget) }
            }
        } finally { path.remove(System.identityHashCode(node)) }
    }

    @Synchronized internal fun actOnRead(id: String, index: Int, value: String?): ScreenSnapshotGuard.Result {
        if (ScreenPolicy.stopped.get()) { clearSnapshot(); return ScreenSnapshotGuard.Result.STOPPED }
        if (!screenGuard.matches(id)) return ScreenSnapshotGuard.Result.STALE
        if (readStopVersion != stopVersion.get()) { clearSnapshot(); return ScreenSnapshotGuard.Result.STALE }
        val node = snapshot.getOrNull(index - 1)
        return try {
            screenGuard.act(id, index, typing = value != null, stopped = { ScreenPolicy.stopped.get() },
                activeWindow = { if (stopVersion.get() == readStopVersion) activeWindow() else null }, refresh = {
                    runCatching { if (node?.refresh() == true) target(node, index) else null }.getOrNull()
                }, apply = {
                    runCatching {
                        if (value == null) node?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
                        else node?.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply {
                            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value)
                        }) == true
                    }.getOrDefault(false)
                })
        } finally { clearSnapshot() }
    }

    fun swipe(x1: Int, y1: Int, x2: Int, y2: Int): Boolean =
        gesture(Path().apply { moveTo(x1.toFloat(), y1.toFloat()); lineTo(x2.toFloat(), y2.toFloat()) }, 300)

    private fun gesture(path: Path, durationMs: Long): Boolean = runCatching {
        dispatchGesture(GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, durationMs)).build(), null, null)
    }.getOrDefault(false)

    fun global(action: Int): Boolean = runCatching { performGlobalAction(action) }.getOrDefault(false)
}
