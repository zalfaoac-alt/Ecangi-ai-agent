package org.ecangi.agent

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.graphics.Rect
import android.os.Bundle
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
    @Volatile private var ownerTouchDetected: Boolean = false

    companion object {
        fun available(): Boolean = active.get() != null
        @Volatile private var active: WeakReference<SovereignAccessibilityService> =
            WeakReference(null)

        /** Must be called on the Android main thread after tool authorization. */
        /**
         * Execute one specific accessibility node action. No stealth monitoring or
         * multi-action script; user touch interaction events abort the active step
         * when Android delivers them. Device-dependent event delivery MUST be tested.
         */
        fun performOne(packageName: String, locator: String,
                       action: String, value: String = ""): JSONObject {
            val service = active.get() ?: return JSONObject()
                .put("status", "ACCESSIBILITY_NOT_ENABLED")
            return service.performTarget(packageName, locator, action, value)
        }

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
        ownerTouchDetected = false
    }

    private fun performTarget(packageName: String, locator: String,
                              action: String, value: String): JSONObject {
        require(packageName.matches(Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+")))
        require(locator.length in 2..160 && !locator.contains('\n'))
        require(action in setOf("click", "scroll_forward", "scroll_backward", "type_text"))
        require(value.length <= 500)
        check(!ownerTouchDetected) {
            "OWNER_TOUCH_INTERRUPTED_AUTOMATION: restart Accessibility service before another action"
        }
        val root = rootInActiveWindow ?: return JSONObject().put("status", "NO_ACTIVE_WINDOW")
        if (root.packageName?.toString() != packageName) {
            return JSONObject().put("status", "ACTIVE_APP_MISMATCH")
                .put("expected", packageName)
                .put("active", root.packageName?.toString().orEmpty().take(120))
        }
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var inspected = 0
        while (queue.isNotEmpty() && inspected < 180) {
            if (ownerTouchDetected) return JSONObject().put("status", "OWNER_TOUCH_ABORTED")
            val node = queue.removeFirst()
            inspected++
            if (node.isVisibleToUser && !node.isPassword) {
                val matches = node.viewIdResourceName == locator ||
                    node.text?.toString() == locator ||
                    node.contentDescription?.toString() == locator
                if (matches) {
                    val okay = when (action) {
                        "click" -> node.isClickable && node.performAction(
                            AccessibilityNodeInfo.ACTION_CLICK)
                        "scroll_forward" -> node.isScrollable && node.performAction(
                            AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
                        "scroll_backward" -> node.isScrollable && node.performAction(
                            AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)
                        "type_text" -> node.isEditable && value.isNotBlank() &&
                            node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT,
                                Bundle().apply {
                                    putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value)
                                })
                        else -> false
                    }
                    return JSONObject().put("status", if (okay) "ANDROID_ACTION_DISPATCHED"
                        else "ANDROID_ACTION_REJECTED")
                        .put("package", packageName).put("locator", locator)
                        .put("action", action)
                        .put("result_verified", false)
                }
            }
            for (i in 0 until node.childCount) {
                if (queue.size + inspected >= 360) break
                node.getChild(i)?.let(queue::addLast)
            }
        }
        return JSONObject().put("status", "TARGET_NOT_FOUND")
            .put("inspected", inspected)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        when (event?.eventType) {
            AccessibilityEvent.TYPE_TOUCH_INTERACTION_START -> ownerTouchDetected = true
            AccessibilityEvent.TYPE_TOUCH_INTERACTION_END -> ownerTouchDetected = false
        }
    }
    override fun onInterrupt() = Unit
    override fun onDestroy() {
        if (active.get() === this) active.clear()
        super.onDestroy()
    }
}
