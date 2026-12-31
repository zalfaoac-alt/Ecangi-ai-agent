package org.ecangi.agent.iaaa.screen

import android.view.accessibility.AccessibilityNodeInfo

/**
 * The owner's absolute ban on erasing the phone, seen from the page itself: Android's own names for its reset pages are
 * the same in every language, where the words on a button are not. Eagle neither reads nor presses anything there.
 * Names from Dot's phase-absolute-bans-dot (4da2e910).
 */
internal object FactoryResetScreen {
    private const val MAX_NODES = 2_000
    private val settings = setOf("com.android.settings", "com.google.android.settings", "com.samsung.android.settings")
    private val ids = setOf(
        "main_clear_scrollview", "main_clear_container", "main_clear_confirm",
        "initiate_main_clear", "execute_main_clear",
        "initiate_master_clear", "execute_master_clear", "master_clear_confirm",
        // The last page before erasing is a general wizard page: inside Settings it is left to the owner.
        "setup_wizard_layout"
    )

    fun mark(packageName: String?, resourceId: String?): Boolean =
        packageName in settings && resourceId != null && resourceId.substringAfter(":id/", "") in ids

    fun shows(root: AccessibilityNodeInfo): Boolean = shows(root.packageName?.toString(), root,
        { it.viewIdResourceName }) { node -> (0 until node.childCount).mapNotNull(node::getChild) }

    /** A Settings page too large to look through is treated as one that may erase the phone. */
    fun <N> shows(packageName: String?, root: N, id: (N) -> String?, children: (N) -> List<N>): Boolean {
        if (packageName !in settings) return false
        val waiting = ArrayDeque(listOf(root))
        var seen = 0
        while (waiting.isNotEmpty()) {
            if (++seen > MAX_NODES) return true
            val node = waiting.removeLast()
            if (mark(packageName, id(node))) return true
            waiting += children(node)
        }
        return false
    }
}
