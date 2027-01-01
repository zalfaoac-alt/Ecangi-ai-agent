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
    private val button = Regex("\\b(btn|button|cta|fab)\\b", RegexOption.IGNORE_CASE)

    /** [own] words, else those [inside], else the [id]; a sensitive word in any of the three is never left out. */
    fun of(own: String, id: String, inside: List<String> = emptyList()): String {
        val names = listOf(own, inside.take(NAMED_BY).joinToString(" "), id)
        val name = names.firstOrNull { it.isNotBlank() }.orEmpty()
        // A name for programmers is all that an icon has: "btn_pay" and "buttonPay" say "pay".
        // Beside other words ("Continue") it says so only when it names a button: "post_item" is a row, not "post".
        val coded = words(id).takeIf { name == id || button.containsMatchIn(it) } ?: id
        val hidden = (inside + inside.joinToString(" ") + coded).distinct()
            .filter { ScreenPolicy.isSensitive(it) && it !in name }
        return (listOf(name) + hidden).joinToString(" ").trim()
    }

    fun of(node: AccessibilityNodeInfo): String {
        val id = node.viewIdResourceName?.substringAfterLast('/').orEmpty()
        // A field to write in is named by itself: the hint inside it is not a button.
        val button = node.isClickable && !node.isEditable
        return of(own(node), id, if (button) described(node) + inside(node) else emptyList())
    }

    private fun words(id: String): String =
        id.replace(Regex("(?<=[a-z0-9])(?=[A-Z])|(?<=[A-Z])(?=[A-Z][a-z])|(?<=[A-Za-z])(?=[0-9])|[_\\-.]+"), " ")

    fun own(node: AccessibilityNodeInfo): String =
        node.text?.toString().orEmpty().ifBlank { node.contentDescription?.toString().orEmpty() }

    private fun pressed(node: AccessibilityNodeInfo, button: Rect): Boolean =
        Rect().also(node::getBoundsInScreen).contains(button.centerX(), button.centerY())

    /** Its second name, when it has words as well. */
    private fun described(node: AccessibilityNodeInfo): List<String> =
        listOf(node.contentDescription?.toString().orEmpty()).filter { it.isNotBlank() && !node.text.isNullOrBlank() }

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
