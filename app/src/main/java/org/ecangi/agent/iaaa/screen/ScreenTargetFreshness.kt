package org.ecangi.agent.iaaa.screen

/** Compares a published element with the refreshed node and currently active window. */
internal object ScreenTargetFreshness {
    data class Window(val id: Int?, val packageName: String)
    data class Node(
        val window: Window, val element: ScreenElement, val visible: Boolean, val enabled: Boolean, val password: Boolean
    )

    /** Gate the actual Android effect, not just the earlier package-event observation. */
    inline fun dispatchNavigation(
        expected: Window, active: Window?, connected: Boolean, stopped: Boolean, effect: () -> Boolean
    ): Boolean? = if (connected && !stopped && expected.id != null && expected == active &&
        expected.packageName.isNotBlank() && !ScreenPolicy.isBlockedPackage(expected.packageName)) effect() else null

    fun matches(
        published: Window, active: Window, target: ScreenElement, node: Node,
        displayWidth: Int, displayHeight: Int, typing: Boolean
    ): Boolean {
        if (published.id == null || published.packageName.isBlank() || published != active || active != node.window ||
            ScreenPolicy.isBlockedPackage(active.packageName) || !node.visible || !node.enabled || node.password) return false
        if (node.element != target || ScreenPolicy.isSensitive(target.text) ||
            target.centerX !in 0 until displayWidth || target.centerY !in 0 until displayHeight) return false
        return !typing || target.editable
    }
}
