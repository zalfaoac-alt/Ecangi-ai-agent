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
 * Test-side synchronization before a click on a control whose position moves with the soft keyboard.
 *
 * The keyboard's inset animates on real display frames while the Compose test clock can already report
 * idle, so bounds sampled at idle can be stale by the time the click is delivered.
 *
 * Rules (no fixed sleeps, no blind retries, no swallowed exceptions):
 * - Keyboard state is read from the root window insets. Missing insets fail explicitly; they are never
 *   treated as "hidden".
 * - The keyboard is awaited only when the caller states the expected state AND the state is requested:
 *   "shown" is awaited only when an editable node holds focus (the keyboard was requested).
 *   "hidden" is awaited only when the caller says so (Stop, after Send has dismissed the keyboard).
 * - The target's bounds and keyboard state must be unchanged for [stableFrames] consecutive real frames.
 * - Every wait has a frame bound; exceeding it fails with the last observed state.
 * - The target is re-fetched immediately before the click; a missing or disabled target fails.
 * - Nothing here changes the app. Assertions after the click are left to the test.
 */
internal object UiSettle {

    /** Whether synchronization is active. Set `eagleSettle=off` to run the unsynchronized control. */
    private val enabled: Boolean
        get() = InstrumentationRegistry.getArguments().getString("eagleSettle", "on") != "off"

    internal data class ImeState(val missingInsets: Boolean, val visible: Boolean, val bottom: Int)

    private fun nextRealFrame(timeoutSeconds: Long = 10) {
        val latch = CountDownLatch(1)
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            Choreographer.getInstance().postFrameCallback { latch.countDown() }
        }
        check(latch.await(timeoutSeconds, TimeUnit.SECONDS)) { "No display frame within $timeoutSeconds s" }
    }

    private fun readIme(compose: AndroidComposeTestRule<*, *>): ImeState {
        var state: ImeState? = null
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val insets = ViewCompat.getRootWindowInsets(compose.activity.window.decorView)
            state = if (insets == null) {
                ImeState(missingInsets = true, visible = false, bottom = 0)
            } else {
                ImeState(
                    missingInsets = false,
                    visible = insets.isVisible(WindowInsetsCompat.Type.ime()),
                    bottom = insets.getInsets(WindowInsetsCompat.Type.ime()).bottom,
                )
            }
        }
        return checkNotNull(state) { "IME state was not read on the main thread" }
    }

    private fun isFocusedEditorPresent(compose: AndroidComposeTestRule<*, *>): Boolean =
        compose.onAllNodes(hasSetTextAction()).fetchSemanticsNodes()
            .any { it.config.getOrNull(SemanticsProperties.Focused) == true }

    private data class Sample(val bounds: Rect, val ime: ImeState)

    private fun sample(compose: AndroidComposeTestRule<*, *>, node: SemanticsNodeInteraction): Sample {
        compose.waitForIdle()
        return Sample(node.fetchSemanticsNode().boundsInRoot, readIme(compose))
    }

    /**
     * Waits for the keyboard state to reach [wantVisible], then for [stableFrames] unchanged real frames,
     * then clicks. [expectKeyboard]: `true` = wait until shown, `false` = wait until hidden, `null` = do not
     * wait for the keyboard (only the bounds must settle).
     */
    fun click(
        compose: AndroidComposeTestRule<*, *>,
        node: SemanticsNodeInteraction,
        name: String,
        expectKeyboard: Boolean? = null,
        stableFrames: Int = 3,
        maxFrames: Int = 120,
        maxImeFrames: Int = 150,
    ) {
        if (!enabled) {
            node.performClick()
            return
        }

        // "shown" is awaited only when the keyboard was requested, i.e. an editor holds focus.
        val wantVisible: Boolean? = when (expectKeyboard) {
            true -> if (isFocusedEditorPresent(compose)) true else null
            false -> false
            null -> null
        }

        var imeFrames = 0
        if (wantVisible != null) {
            var current = sample(compose, node)
            while (current.ime.missingInsets || current.ime.visible != wantVisible) {
                check(imeFrames++ < maxImeFrames) {
                    "$name: keyboard never reached visible=$wantVisible within $maxImeFrames frames; last=$current"
                }
                nextRealFrame()
                current = sample(compose, node)
            }
        }

        var last = sample(compose, node)
        check(!last.ime.missingInsets) { "$name: root window insets are unavailable; cannot synchronize" }
        var stable = 0
        var frames = 0
        while (stable < stableFrames) {
            check(frames++ < maxFrames) { "$name never settled within $maxFrames frames; last=$last" }
            nextRealFrame()
            val now = sample(compose, node)
            check(!now.ime.missingInsets) { "$name: root window insets became unavailable while settling" }
            stable = if (now == last) stable + 1 else 0
            last = now
        }

        // Verify the target immediately before the click. fetchSemanticsNode throws if the node is gone.
        val target = node.fetchSemanticsNode()
        check(target.config.getOrNull(SemanticsProperties.Disabled) == null) { "$name is disabled at click time" }

        node.performClick()
        android.util.Log.i(
            "EagleClickSettle",
            "name=$name enabled=$enabled expect=$expectKeyboard wantVisible=$wantVisible " +
                "imeFrames=$imeFrames frames=$frames clicked=${last.bounds} ime=${last.ime}",
        )
    }
}
