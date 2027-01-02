package org.ecangi.agent.iaaa.screen

/** Compares a published element with the refreshed node and currently active window. */
internal object ScreenTargetFreshness {
    data class Window(val id: Int?, val packageName: String)
    data class Node(
        val window: Window, val element: ScreenElement, val visible: Boolean, val enabled: Boolean,
            val password: Boolean
    )

    fun matches(
        published: Window, active: Window, target: ScreenElement, node: Node,
        displayWidth: Int, displayHeight: Int, typing: Boolean, permit: ScreenPermit
    ): Boolean {
        return windowMatches(published, active, node, permit) && node.element == target &&
            permit.mayTouch(target, active.packageName) && inViewport(target, displayWidth, displayHeight) &&
            if (typing) target.editable else target.clickable
    }

    private fun windowMatches(published: Window, active: Window, node: Node, permit: ScreenPermit): Boolean =
        published.id != null && published.packageName.isNotBlank() && published == active && active == node.window &&
            permit.mayWorkIn(active.packageName) && node.visible && node.enabled && !node.password

    private fun inViewport(target: ScreenElement, width: Int, height: Int): Boolean =
        target.left >= 0 && target.top >= 0 && target.right <= width && target.bottom <= height &&
            target.left < target.right && target.top < target.bottom &&
            target.centerX in 0 until width && target.centerY in 0 until height
}
