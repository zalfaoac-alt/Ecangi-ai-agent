package org.ecangi.agent.iaaa.screen

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo

/**
 * What a control on the screen is called. Many buttons have no words of their own: "Pay now" is a separate text inside
 * them. Such a button takes the words inside it, so that Eagle can name it and the owner's rule about buttons that
 * pay, send or delete sees them too.
 */
internal object ScreenLabel {
    private const val NAMED_BY = 6
    private const val LOOKED_AT = 80
    private const val DEPTH = 12

    /** [own] words, else those [inside], else the [id]; a sensitive word in any of the three is never left out. */
    fun of(own: String, id: String, inside: List<String> = emptyList()): String {
        val names = listOf(own, inside.take(NAMED_BY).joinToString(" "), id)
        val name = names.firstOrNull { it.isNotBlank() }.orEmpty()
        val hidden = (inside + id).filter { ScreenPolicy.isSensitive(it) && it !in name }
        return (listOf(name) + hidden).joinToString(" ").trim()
    }

    fun of(node: AccessibilityNodeInfo): String {
        val id = node.viewIdResourceName?.substringAfterLast('/').orEmpty()
        // A field to write in is named by itself: the hint inside it is not a button.
        return of(own(node), id, if (node.isClickable && !node.isEditable) inside(node) else emptyList())
    }

    fun own(node: AccessibilityNodeInfo): String =
        node.text?.toString().orEmpty().ifBlank { node.contentDescription?.toString().orEmpty() }

    private fun pressed(node: AccessibilityNodeInfo, button: Rect): Boolean =
        Rect().also(node::getBoundsInScreen).contains(button.centerX(), button.centerY())

    /** The words a tap in the middle of [button] would press: its own labels, and any control under that point. */
    private fun inside(button: AccessibilityNodeInfo): List<String> {
        val area = Rect().also(button::getBoundsInScreen)
        val words = mutableListOf<String>()
        var looked = 0
        fun look(node: AccessibilityNodeInfo, depth: Int) {
            generateSequence(0) { it + 1 }.take(node.childCount).takeWhile { looked++ < LOOKED_AT && depth < DEPTH }
                .mapNotNull(node::getChild).filter { it.isVisibleToUser && (!it.isClickable || pressed(it, area)) }
                .forEach { child ->
                    own(child).takeIf { it.isNotBlank() }?.let(words::add)
                    look(child, depth + 1)
                }
        }
        look(button, 0)
        return words
    }
}
