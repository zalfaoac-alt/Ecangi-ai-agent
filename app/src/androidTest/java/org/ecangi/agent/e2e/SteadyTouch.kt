package org.ecangi.agent.e2e

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick

/** The keyboard that typing brought up still moves the row; a touch aimed at the button's old place would miss it. */
internal fun ComposeTestRule.pressSendWhenStill() {
    var seen: Rect? = null
    var since = System.nanoTime()
    waitUntil(45_000L) {
        val now = onNodeWithContentDescription("Send").fetchSemanticsNode().boundsInWindow
        if (now != seen) { seen = now; since = System.nanoTime() }
        System.nanoTime() - since > 600_000_000L
    }
    onNodeWithContentDescription("Send").performClick()
}
