package org.ignacio.next.device

import android.accessibilityservice.AccessibilityService
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.lang.ref.WeakReference

data class UiReceipt(val status: String, val detail: String, val packageName: String = "")

/** A single on-demand Accessibility service. Android always controls its activation. */
class DeviceAccessService : AccessibilityService() {
    companion object {
        @Volatile private var active = WeakReference<DeviceAccessService>(null)
        fun instance(): DeviceAccessService? = active.get()
        fun connected() = instance() != null
        fun foregroundPackage() = instance()?.rootInActiveWindow?.packageName?.toString().orEmpty()
    }
    override fun onServiceConnected() { active = WeakReference(this) }
    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() = Unit
    override fun onDestroy() {
        if (active.get() === this) active.clear()
        super.onDestroy()
    }

    fun inspect(): UiReceipt {
        val root = rootInActiveWindow ?: return UiReceipt("NOT_EXECUTED", "No active UI window")
        val packageName = root.packageName?.toString().orEmpty()
        val labels = mutableListOf<String>()
        fun walk(node: AccessibilityNodeInfo, depth: Int) {
            if (labels.size >= 65 || depth > 10) return
            if (node.isPassword) labels.add("[password field hidden]")
            else if (node.isEditable) labels.add("[editable text hidden]")
            else {
                val content = listOf(node.text?.toString().orEmpty().trim(),
                    node.contentDescription?.toString().orEmpty().trim())
                    .filter { it.isNotBlank() }.distinct().joinToString(" — ").take(160)
                if (content.isNotEmpty()) labels.add(content)
            }
            for (i in 0 until node.childCount) node.getChild(i)?.let { walk(it, depth + 1) }
        }
        walk(root, 0)
        return UiReceipt("READ_ONLY",
            if (labels.isEmpty()) "No readable UI text" else labels.joinToString("\n"),
            packageName)
    }

    private fun matches(root: AccessibilityNodeInfo, target: String): List<AccessibilityNodeInfo> {
        val result = mutableListOf<AccessibilityNodeInfo>()
        val normalized = target.trim().lowercase()
        fun visit(node: AccessibilityNodeInfo, depth: Int) {
            if (depth > 12 || result.size > 20) return
            if (!node.isPassword) {
                val label = node.text?.toString().orEmpty().trim().lowercase()
                val description = node.contentDescription?.toString().orEmpty().trim().lowercase()
                if (label == normalized || description == normalized) result.add(node)
            }
            for (i in 0 until node.childCount) node.getChild(i)?.let { visit(it, depth + 1) }
        }
        visit(root, 0)
        return result
    }

    fun tap(targetLabel: String, expectedPackage: String): UiReceipt {
        val root = rootInActiveWindow ?: return UiReceipt("NOT_EXECUTED", "No active UI")
        val pkg = root.packageName?.toString().orEmpty()
        if (pkg != expectedPackage) return UiReceipt("NOT_EXECUTED",
            "Foreground application changed; action blocked", pkg)
        if (targetLabel.isBlank() || targetLabel.length > 160)
            return UiReceipt("NOT_EXECUTED", "Invalid target label", pkg)
        val candidates = matches(root, targetLabel)
        if (candidates.size != 1) return UiReceipt("NOT_EXECUTED",
            if (candidates.isEmpty()) "Target not found" else "Ambiguous target", pkg)
        var target: AccessibilityNodeInfo? = candidates.first()
        var depth = 0
        while (target != null && !target.isClickable && depth++ < 8) target = target.parent
        if (target == null || !target.isEnabled || !target.isClickable)
            return UiReceipt("NOT_EXECUTED", "No clickable target", pkg)
        val dispatched = target.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        return UiReceipt(if (dispatched) "ACTION_DISPATCHED" else "NOT_EXECUTED",
            if (dispatched) "Tap dispatched; verify on-screen result"
            else "Tap was rejected", pkg)
    }

    fun type(value: String, expectedPackage: String): UiReceipt {
        val root = rootInActiveWindow ?: return UiReceipt("NOT_EXECUTED", "No active UI")
        val pkg = root.packageName?.toString().orEmpty()
        if (pkg != expectedPackage) return UiReceipt("NOT_EXECUTED", "App changed", pkg)
        if (value.length !in 1..2000) return UiReceipt("NOT_EXECUTED",
            "Invalid input text length", pkg)
        val node = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            ?: return UiReceipt("NOT_EXECUTED", "No focused input field", pkg)
        if (!node.isEditable || node.isPassword) return UiReceipt("NOT_EXECUTED",
            "Focused field is protected or not editable", pkg)
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value)
        }
        val sent = node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        return UiReceipt(if (sent) "ACTION_DISPATCHED" else "NOT_EXECUTED",
            if (sent) "Typing dispatched; verify result" else "Typing failed", pkg)
    }

    fun scroll(expectedPackage: String): UiReceipt {
        val root = rootInActiveWindow ?: return UiReceipt("NOT_EXECUTED", "No active UI")
        val pkg = root.packageName?.toString().orEmpty()
        if (pkg != expectedPackage) return UiReceipt("NOT_EXECUTED", "App changed", pkg)
        fun find(node: AccessibilityNodeInfo, depth: Int): AccessibilityNodeInfo? {
            if (depth > 12) return null
            if (node.isScrollable) return node
            for (i in 0 until node.childCount) {
                val child = node.getChild(i) ?: continue
                find(child, depth + 1)?.let { return it }
            }
            return null
        }
        val node = find(root, 0) ?: return UiReceipt("NOT_EXECUTED",
            "No scrollable UI element", pkg)
        val sent = node.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
        return UiReceipt(if (sent) "ACTION_DISPATCHED" else "NOT_EXECUTED",
            if (sent) "Scroll dispatched; verify screen" else "Scroll failed", pkg)
    }
}
