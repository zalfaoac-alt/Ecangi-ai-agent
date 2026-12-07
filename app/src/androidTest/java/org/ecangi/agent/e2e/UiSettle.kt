package org.ecangi.agent.e2e

import android.view.Choreographer
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.test.performClick
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * The soft keyboard's inset animation moves the composer on real display frames, while the Compose
 * test clock can already report idle. A click computed from bounds taken during that movement can miss.
 * This waits for real Choreographer frames (not a fixed delay) until the target and the IME inset are
 * unchanged for [stableFrames] consecutive frames, then clicks.
 */
internal object UiSettle {
    private val enabled: Boolean
        get() = InstrumentationRegistry.getArguments().getString("eagleSettle", "on") != "off"

    private fun nextRealFrame() {
        val latch = CountDownLatch(1)
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            Choreographer.getInstance().postFrameCallback { latch.countDown() }
        }
        check(latch.await(10, TimeUnit.SECONDS)) { "No display frame within 10 s" }
    }

    private fun imeBottom(compose: AndroidComposeTestRule<*, *>): Int {
        var bottom = -1
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val decor = compose.activity.window.decorView
            val insets = ViewCompat.getRootWindowInsets(decor)
            bottom = (insets?.getInsets(WindowInsetsCompat.Type.ime())?.bottom ?: -1) +
                (if (insets?.isVisible(WindowInsetsCompat.Type.ime()) == true) 100_000 else 0)
        }
        return bottom
    }

    private fun sample(compose: AndroidComposeTestRule<*, *>, node: SemanticsNodeInteraction): Pair<Rect, Int> {
        compose.waitForIdle()
        return node.fetchSemanticsNode().boundsInRoot to imeBottom(compose)
    }

    fun click(compose: AndroidComposeTestRule<*, *>, node: SemanticsNodeInteraction, name: String,
              expectKeyboard: Boolean? = null, stableFrames: Int = 3, maxFrames: Int = 120, maxImeFrames: Int = 150) {
        var last = sample(compose, node)
        val first = last
        var stable = 0
        var frames = 0
        // A focused editor has asked for the soft keyboard; on API 35 it can appear after Compose reports
        // idle and move the composer while the click is delivered (run 47866540201: click at y=1704 with
        // the IME hidden, button at y=884 with the IME shown right after, Send handler never ran).
        val editorFocused = runCatching {
            compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes()
                .any { it.config.getOrNull(SemanticsProperties.Focused) == true }
        }.getOrDefault(false)
        // Send: the focused editor has requested the keyboard, so wait until it is shown.
        // Stop: Send has just hidden the keyboard (button 884 -> 1830 in run 47871294215), so wait until hidden.
        var imeFrames = 0
        val wantShown = expectKeyboard == true && editorFocused
        val wantHidden = expectKeyboard == false
        if (enabled && (wantShown || wantHidden)) while ((last.second >= 100_000) != wantShown) {
            check(imeFrames++ < maxImeFrames) { "$name: keyboard never reached shown=$wantShown; last=$last" }
            nextRealFrame()
            last = sample(compose, node)
        }
        if (enabled) while (stable < stableFrames) {
            check(frames++ < maxFrames) { "$name never settled within $maxFrames frames; last=$last" }
            nextRealFrame()
            val now = sample(compose, node)
            stable = if (now == last) stable + 1 else 0
            last = now
        }
        node.performClick()
        val after = runCatching { sample(compose, node) }.getOrNull()
        android.util.Log.i("EagleClickSettle", "name=$name settle=$enabled expect=$expectKeyboard focused=$editorFocused imeFrames=$imeFrames frames=$frames first=$first clicked=$last after=$after")
    }
}
