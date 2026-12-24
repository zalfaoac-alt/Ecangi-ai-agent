package org.ecangi.agent.iaaa.screen

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Rect
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityWindowInfo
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

    internal val phoneLaunchProbe = org.ecangi.agent.iaaa.phone.WindowLaunchProbe()

    @Volatile var currentPackage: String = ""
        private set
    private val snapshot = mutableListOf<Pair<ScreenElement, AccessibilityNodeInfo>>()
    private var snapshotWindowId: Int? = null
    private var snapshotPackage = ""
    private var overlay: EagleOverlay? = null
    private val dock by lazy { org.ecangi.agent.cleanv2.dock.EagleDock(this) }
    @Volatile private var activityLight: ScreenActivityLight? = null

    override fun onServiceConnected() {
        instance = this; org.ecangi.agent.iaaa.deepmemory.DeviceKey.init(this); org.ecangi.agent.iaaa.diag.Diagnostics.install(this)   // storage fails closed; crashes recorded
        // Turning Eagle on in Android Accessibility (behind Android's own warning) is the owner's consent
        // for screen control, so the Screen module is on with it by default. Android also reconnects the service after
        // every restart: that is no new decision, so a module the owner switched off in Eagle stays off.
        runCatching { ModuleRegistry.forApp(applicationContext).enableByDefault(ScreenModule.ID) }
        if (FloatingButtons.shown(this)) floatingButtons(true)   // owner's choice: off unless he turns them on
        activityLight = runCatching { ScreenActivityLight(this) }.getOrNull()
    }

    /** Main thread: shows or removes the floating Stop button (the owner's menu choice). */
    fun floatingButtons(on: Boolean) {
        if (on && overlay == null) { overlay = EagleOverlay(this).also { it.show() } }
        else if (!on) { overlay?.remove(); overlay = null }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event != null && isOverlayWindow(event.windowId)) return   // Eagle's own panels are not the app in front
        event?.packageName?.toString()?.let { if (it.isNotBlank()) currentPackage = it }
        if (event?.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED)   // P6: no duplicate buttons over Eagle itself
            event.packageName?.toString()?.takeIf { it.isNotBlank() }?.let { overlay?.ownAppInFront(it == packageName) }
        if (event?.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
            !ScreenPolicy.stopped.get() && ModuleRegistry.activeOrNull()?.isEnabled(ScreenModule.ID) == true) {
            val pkg = event.packageName?.toString().orEmpty()
            if (phoneLaunchProbe.expects(pkg)) {
                val active = runCatching { rootInActiveWindow?.packageName?.toString() }.getOrNull()
                if (active == pkg) phoneLaunchProbe.observe(pkg, event.eventTime, android.os.SystemClock.uptimeMillis())
            }
        }
        val light = activityLight
        if (event?.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && light?.observing() == true)
            light.windowChanged(runCatching { rootInActiveWindow?.packageName?.toString() }.getOrNull().orEmpty())
    }

    private fun isOverlayWindow(windowId: Int): Boolean = runCatching {
        windows.firstOrNull { it.id == windowId }?.let { it.type != AccessibilityWindowInfo.TYPE_APPLICATION } == true
    }.getOrDefault(false)

    /**
     * The window Eagle works on: the active one, unless that is Eagle's own panel or chat while another app is
     * open beside it (the bottom panel); then the top application window of the other app.
     */
    private fun workRoot(): AccessibilityNodeInfo? {
        val active = runCatching { rootInActiveWindow }.getOrNull()
        if (active != null && active.packageName?.toString() != packageName) return active
        val other = runCatching {
            windows.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }.sortedByDescending { it.layer }
                .firstNotNullOfOrNull { w -> w.root?.takeIf { it.packageName?.toString() != packageName } }
        }.getOrNull()
        return other ?: active
    }

    fun toggleDock() { if (dock.isShown) dock.hide() else dock.show() }

    override fun onInterrupt() = Unit

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        disconnect()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        disconnect()
        super.onDestroy()
    }

    private fun disconnect() {
        if (instance === this) instance = null
        synchronized(this) { clearSnapshot() }
        phoneLaunchProbe.clear()
        overlay?.remove()
        overlay = null
        activityLight?.remove()
        activityLight = null
    }

    /** Visible elements of the active window, numbered from 1 (DroidRun Portal traversal, simplified). */
    @Synchronized fun readScreen(): List<ScreenElement> {
        clearSnapshot()
        val root = workRoot() ?: return emptyList()
        val packageName = root.packageName?.toString()?.takeIf { it.isNotBlank() } ?: return emptyList()
        currentPackage = packageName
        if (ScreenPolicy.isBlockedPackage(packageName)) return emptyList()
        snapshotWindowId = root.windowId
        snapshotPackage = packageName
        val screen = Rect(0, 0, resources.displayMetrics.widthPixels, resources.displayMetrics.heightPixels)
        val light = activityLight
        val lease = light?.begin(packageName, ScreenActivitySignal.Operation.READ)
        return try {
            collect(root, screen, 0, mutableSetOf())
            snapshot.map { it.first }
        } finally { light?.finish(lease) }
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
                snapshot += element to copyOf(node)
            }
            for (i in 0 until node.childCount) node.getChild(i)?.let { collect(it, screen, depth + 1, path) }
        } finally {
            path.remove(key)
        }
    }

    private fun copyOf(node: AccessibilityNodeInfo): AccessibilityNodeInfo =
        if (android.os.Build.VERSION.SDK_INT >= 30) AccessibilityNodeInfo(node)
        else AccessibilityNodeInfo::class.java.getMethod("obtain", AccessibilityNodeInfo::class.java)
            .invoke(null, node) as AccessibilityNodeInfo

    /**
     * Screen control was switched off. Taps and typing hold this monitor from their last check to their dispatch, so
     * once this returns no earlier one can still reach the screen.
     */
    internal fun endScreenWork() {
        synchronized(this) { clearSnapshot() }
        activityLight?.clear()
    }

    @Synchronized fun element(index: Int): ScreenElement? = snapshot.getOrNull(index - 1)?.first

    internal suspend fun tap(target: ScreenElement, permit: ScreenPermit) = withContext(Dispatchers.Main.immediate) {
        val light = activityLight
        var lease: ScreenActivitySignal.Lease? = null
        try {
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
                        val failure = submitTap(target, permit, callback) { app ->
                            lease = light?.begin(app, ScreenActivitySignal.Operation.TAP)
                        }
                        if (failure != null && continuation.isActive) continuation.resume(failure)
                    }
                }
            } ?: TapDispatch.UNCONFIRMED
        } finally { light?.finish(lease) }
    }

    @Synchronized
    private fun submitTap(target: ScreenElement, permit: ScreenPermit, callback: GestureResultCallback,
                          onValidated: (String) -> Unit): TapDispatch? {
        if (validatedCurrentNode(target, permit, typing = false) == null) return TapDispatch.STALE_SCREEN
        onValidated(snapshotPackage)
        // Consume these indices even when dispatch fails; no stale indexed retry.
        clearSnapshot()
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

    /** Caller holds the snapshot monitor and Android's main thread up to dispatch. */
    private fun validatedCurrentNode(target: ScreenElement, permit: ScreenPermit,
                                     typing: Boolean): AccessibilityNodeInfo? {
        if (instance !== this || !permit.valid()) return null
        val (element, node) = snapshot.getOrNull(target.index - 1) ?: return null
        if (element !== target) return null
        return try {
            val root = workRoot() ?: return null
            if (!node.refresh()) return null
            val active = ScreenTargetFreshness.Window(root.windowId, root.packageName?.toString().orEmpty())
            val liveWindow = ScreenTargetFreshness.Window(node.windowId, node.packageName?.toString().orEmpty())
            val label = node.text?.toString().orEmpty().ifBlank { node.contentDescription?.toString().orEmpty() }
                .ifBlank { node.viewIdResourceName?.substringAfterLast('/').orEmpty() }
            val bounds = Rect().also { node.getBoundsInScreen(it) }
            val current = ScreenElement(target.index, label, node.className?.toString()?.substringAfterLast('.').orEmpty(),
                bounds.left, bounds.top, bounds.right, bounds.bottom, node.isClickable, node.isEditable, node.isScrollable)
            val display = resources.displayMetrics
            node.takeIf {
                ScreenTargetFreshness.matches(
                    ScreenTargetFreshness.Window(snapshotWindowId, snapshotPackage), active, target,
                    ScreenTargetFreshness.Node(liveWindow, current, node.isVisibleToUser, node.isEnabled, node.isPassword),
                    display.widthPixels, display.heightPixels, typing
                ) && workRoot()?.let { again ->
                    again.windowId == active.id && again.packageName?.toString() == active.packageName
                } == true && permit.valid()
            }
        } catch (_: RuntimeException) {
            null
        }
    }

    private fun clearSnapshot() {
        snapshot.clear()
        snapshotWindowId = null
        snapshotPackage = ""
    }

    internal suspend fun type(target: ScreenElement, value: String, permit: ScreenPermit): TapDispatch =
        withContext(Dispatchers.Main.immediate) { submitText(target, value, permit) }

    @Synchronized private fun submitText(target: ScreenElement, value: String, permit: ScreenPermit): TapDispatch {
        val node = validatedCurrentNode(target, permit, typing = true) ?: return TapDispatch.STALE_SCREEN
        val light = activityLight
        val lease = light?.begin(snapshotPackage, ScreenActivitySignal.Operation.TYPE)
        clearSnapshot()
        val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value) }
        return try {
            if (node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) TapDispatch.COMPLETED
            else TapDispatch.UNCONFIRMED
        } catch (_: RuntimeException) {
            TapDispatch.UNCONFIRMED
        } finally { light?.finish(lease) }
    }

    fun global(action: Int): Boolean = runCatching { performGlobalAction(action) }.getOrDefault(false)
}
