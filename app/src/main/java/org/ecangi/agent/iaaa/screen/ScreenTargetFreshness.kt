package org.ecangi.agent.iaaa.screen

/** Compares a published element with the refreshed node and currently active window. */
internal object ScreenTargetFreshness {
    data class Window(val id: Int?, val packageName: String)
    data class Node(
        val window: Window, val element: ScreenElement, val visible: Boolean, val enabled: Boolean, val password: Boolean
    )

    fun matches(
        published: Window, active: Window, target: ScreenElement, node: Node,
        displayWidth: Int, displayHeight: Int, typing: Boolean
    ): Boolean {
        if (published.id == null || published.packageName.isBlank() || published != active || active != node.window ||
            ScreenPolicy.isBlockedPackage(active.packageName) || !node.visible || !node.enabled || node.password) return false
        if (node.element != target || ScreenPolicy.isSensitive(target.text) ||
            target.left < 0 || target.top < 0 || target.right > displayWidth || target.bottom > displayHeight ||
            target.left >= target.right || target.top >= target.bottom ||
            target.centerX !in 0 until displayWidth || target.centerY !in 0 until displayHeight) return false
        return if (typing) target.editable else target.clickable
    }
}
