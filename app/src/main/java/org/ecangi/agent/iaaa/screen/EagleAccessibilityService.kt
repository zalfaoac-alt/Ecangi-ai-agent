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
    @Volatile private var activityLight: ScreenActivityLight? = null

    override fun onServiceConnected() {
        instance = this; org.ecangi.agent.iaaa.deepmemory.DeviceKey.init(this); org.ecangi.agent.iaaa.diag.Diagnostics.install(this)   // storage fails closed; crashes recorded
        // Turning Eagle on in Android Accessibility (behind Android's own warning) is the owner's consent
        // for screen control, so the Screen module is switched on with it; the owner can still turn it off.
        runCatching { ModuleRegistry.forApp(applicationContext).setEnabled(ScreenModule.ID, true, confirmed = true) }
        overlay = EagleOverlay(this).also { it.show() }
        activityLight = runCatching { ScreenActivityLight(this) }.getOrNull()
        org.ecangi.agent.cleanv2.FloatingMicOwnership.overlayConnected()
    }

    /** Called on the main thread by the chat's dictation. */
    fun pauseFloatingMic(paused: Boolean): Boolean = overlay?.pauseForDictation(paused) ?: false

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        event?.packageName?.toString()?.let { if (it.isNotBlank()) currentPackage = it }
        val light = activityLight
        if (event?.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && light?.observing() == true)
            light.windowChanged(runCatching { rootInActiveWindow?.packageName?.toString() }.getOrNull().orEmpty())
    }

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        instance = null
        overlay?.remove()
        overlay = null
        activityLight?.remove()
        activityLight = null
        super.onDestroy()
    }

    /** Visible elements of the active window, numbered from 1 (DroidRun Portal traversal, simplified). */
    @Synchronized fun readScreen(): List<ScreenElement> {
        clearSnapshot()
        val root = runCatching { rootInActiveWindow }.getOrNull() ?: return emptyList()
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
                        val failure = submitTap(target, callback) { app ->
                            lease = light?.begin(app, ScreenActivitySignal.Operation.TAP)
                        }
                        if (failure != null && continuation.isActive) continuation.resume(failure)
                    }
                }
            } ?: TapDispatch.UNCONFIRMED
        } finally { light?.finish(lease) }
    }

    @Synchronized
    private fun submitTap(target: ScreenElement, callback: GestureResultCallback, onValidated: (String) -> Unit): TapDispatch? {
        if (validatedCurrentNode(target, typing = false) == null) return TapDispatch.STALE_SCREEN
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

    private fun activeNavigationWindow(): ScreenTargetFreshness.Window? =
        runCatching { rootInActiveWindow?.let { ScreenTargetFreshness.Window(it.windowId, it.packageName?.toString().orEmpty()) } }
            .getOrNull()

    internal suspend fun navigationWindow(usePublished: Boolean): ScreenTargetFreshness.Window? =
        withContext(Dispatchers.Main.immediate) { captureNavigationWindow(usePublished) }

    @Synchronized private fun captureNavigationWindow(usePublished: Boolean): ScreenTargetFreshness.Window? {
        if (instance !== this || ScreenPolicy.stopped.get()) return null
        val active = activeNavigationWindow() ?: return null
        return if (usePublished && snapshotWindowId != null) ScreenTargetFreshness.Window(snapshotWindowId, snapshotPackage)
            else active
    }

    internal suspend fun navigate(expected: ScreenTargetFreshness.Window, effect: () -> Boolean): Boolean? =
        withContext(Dispatchers.Main.immediate) {
            submitNavigation(expected, effect)
        }

    @Synchronized private fun submitNavigation(expected: ScreenTargetFreshness.Window, effect: () -> Boolean): Boolean? =
        ScreenTargetFreshness.dispatchNavigation(expected, activeNavigationWindow(), instance === this, ScreenPolicy.stopped.get()) {
            clearSnapshot()
            effect()
        }

    internal fun swipe(x1: Int, y1: Int, x2: Int, y2: Int): Boolean =
        gesture(Path().apply { moveTo(x1.toFloat(), y1.toFloat()); lineTo(x2.toFloat(), y2.toFloat()) }, 300)

    private fun gesture(path: Path, durationMs: Long): Boolean {
        val light = activityLight
        val app = runCatching { rootInActiveWindow?.packageName?.toString() }.getOrNull().orEmpty()
        val lease = light?.begin(app, ScreenActivitySignal.Operation.SWIPE)
        val callback = if (lease == null) null else object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) { light?.finish(lease) }
            override fun onCancelled(gestureDescription: GestureDescription?) { light?.abandon(lease) }
        }
        return runCatching {
            dispatchGesture(GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(path, 0, durationMs)).build(), callback, null)
        }.getOrDefault(false).also { accepted -> if (!accepted) light?.abandon(lease) }
    }

    /** Caller holds the snapshot monitor and Android's main thread up to dispatch. */
    private fun validatedCurrentNode(target: ScreenElement, typing: Boolean): AccessibilityNodeInfo? {
        if (instance !== this || ScreenPolicy.stopped.get()) return null
        val (element, node) = snapshot.getOrNull(target.index - 1) ?: return null
        if (element !== target) return null
        return try {
            val root = rootInActiveWindow ?: return null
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
                ) && rootInActiveWindow?.let { again ->
                    again.windowId == active.id && again.packageName?.toString() == active.packageName
                } == true && !ScreenPolicy.stopped.get()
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

    internal suspend fun type(target: ScreenElement, value: String): TapDispatch = withContext(Dispatchers.Main.immediate) {
        submitText(target, value)
    }

    @Synchronized private fun submitText(target: ScreenElement, value: String): TapDispatch {
        val node = validatedCurrentNode(target, typing = true) ?: return TapDispatch.STALE_SCREEN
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

    internal fun global(action: Int): Boolean = runCatching { performGlobalAction(action) }.getOrDefault(false)
}
