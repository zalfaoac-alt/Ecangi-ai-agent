package org.ecangi.agent

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.graphics.Rect
import org.json.JSONArray
import org.json.JSONObject
import java.lang.ref.WeakReference
import java.util.ArrayDeque

/**
 * An owner-enabled accessibility service for a one-time, read-only UI tree snapshot.
 * NO capture in onAccessibilityEvent; NO taps, typing, background monitoring or storage.
 * Screen content leaves this service only after a separate explicit per-call UI approval.
 */
object AccessibilityNodePrivacy {
    fun text(value: CharSequence?, isPassword: Boolean, isEditable: Boolean): String =
        if (isPassword || isEditable) "[REDACTED_INPUT]"
        else value?.toString()?.take(160).orEmpty()
}

class SovereignAccessibilityService : AccessibilityService() {
    companion object {
        @Volatile private var active: WeakReference<SovereignAccessibilityService> =
            WeakReference(null)

        /** Must be called on the Android main thread after tool authorization. */
        fun snapshotOnce(maxNodes: Int = 120): JSONObject {
            require(maxNodes in 1..200)
            val service = active.get() ?: return JSONObject()
                .put("status", "ACCESSIBILITY_NOT_ENABLED")
                .put("hint", "Manually enable Ignacio accessibility in Android Settings.")
                .put("actions_executed", false)
            return service.capture(maxNodes)
        }
    }

    private fun capture(maxNodes: Int): JSONObject {
        val root = rootInActiveWindow ?: return JSONObject()
            .put("status", "NO_ACTIVE_WINDOW_OR_ANDROID_RESTRICTED")
            .put("actions_executed", false)
        val nodes = JSONArray()
        val pending = ArrayDeque<AccessibilityNodeInfo>()
        pending.add(root)
        var inspected = 0
        while (!pending.isEmpty() && inspected < maxNodes) {
            val node = pending.removeFirst()
            inspected++
            if (node.isVisibleToUser) {
                val bounds = Rect()
                node.getBoundsInScreen(bounds)
                val protected = node.isPassword || node.isEditable
                nodes.put(JSONObject()
                    .put("class", node.className?.toString().orEmpty().take(120))
                    .put("viewId", node.viewIdResourceName.orEmpty().take(160))
                    .put("text", AccessibilityNodePrivacy.text(node.text, protected, protected))
                    .put("description", AccessibilityNodePrivacy.text(node.contentDescription, protected, protected))
                    .put("clickable", node.isClickable)
                    .put("bounds", JSONArray().put(bounds.left).put(bounds.top)
                        .put(bounds.right).put(bounds.bottom)))
            }
            for (i in 0 until node.childCount) {
                if (pending.size + inspected >= maxNodes * 2) break
                node.getChild(i)?.let { pending.addLast(it) }
            }
        }
        return JSONObject().put("status", "OWNER_APPROVED_READ_ONLY_SNAPSHOT")
            .put("package", root.packageName?.toString().orEmpty().take(120))
            .put("nodes", nodes)
            .put("truncated", pending.isNotEmpty())
            .put("actions_executed", false)
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        active = WeakReference(this)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() = Unit
    override fun onDestroy() {
        if (active.get() === this) active.clear()
        super.onDestroy()
    }
}
