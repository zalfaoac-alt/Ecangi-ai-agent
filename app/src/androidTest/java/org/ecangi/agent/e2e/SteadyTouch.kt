package org.ecangi.agent.e2e

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick

/**
 * Where a node stands, asked on the screen's own thread. Working out a place looks at the same records the drawing keeps:
 * asked from the test's thread in the middle of a drawing it ends in "Detected multithreaded access to SnapshotStateObserver".
 */
internal fun ComposeTestRule.placeOf(node: SemanticsNodeInteraction): Rect {
    val found = node.fetchSemanticsNode()
    return runOnUiThread { found.boundsInWindow }
}

/** The keyboard that typing brought up still moves the row; a touch aimed at the button's old place would miss it. */
internal fun ComposeTestRule.pressSendWhenStill() {
    var seen: Rect? = null
    var since = System.nanoTime()
    waitUntil(45_000L) {
        val now = placeOf(onNodeWithContentDescription("Send"))
        if (now != seen) { seen = now; since = System.nanoTime() }
        System.nanoTime() - since > 600_000_000L
    }
    onNodeWithContentDescription("Send").performClick()
}
