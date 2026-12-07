package org.ecangi.agent.e2e

import android.app.LocaleManager
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
import android.os.ParcelFileDescriptor
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.*
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.ResolvedTextDirection
import kotlin.math.abs
import androidx.compose.ui.unit.DpRect
import java.io.File
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.ecangi.agent.R
import org.ecangi.agent.cleanv2.CleanChatActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@OptIn(ExperimentalTestApi::class)
class D5DeviceLayoutAcceptanceTest : InstrumentationBase() {
    @Test fun arabicHomeAndHistoryInPortraitAndLandscape() = verifyLayout("ar")
    @Test fun frenchHomeAndHistoryInPortraitAndLandscape() = verifyLayout("fr")

    private fun verifyLayout(locale: String) {
        check(Build.HARDWARE in setOf("ranchu", "goldfish")) { "This test sets font scale on a disposable emulator only" }
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        fun shell(command: String): String = ParcelFileDescriptor.AutoCloseInputStream(
            instrumentation.uiAutomation.executeShellCommand(command)
        ).bufferedReader().use { it.readText().trim() }
        val manager = checkNotNull(instrumentation.targetContext.getSystemService(LocaleManager::class.java))
        val previousLocales = manager.applicationLocales
        val previousScale = shell("settings get system font_scale")
        try {
            manager.applicationLocales = LocaleList.forLanguageTags(locale)
            shell("settings put system font_scale 1.6")
            val measurements = mutableListOf<String>()
            val clipped = mutableListOf<String>()
            val portraitInk = mutableMapOf<String, InkExtent>()
            fun saveMeasurements() {
                val dir = checkNotNull(instrumentation.targetContext.getExternalFilesDir("ignacio-ui-screenshots"))
                check(dir.isDirectory || dir.mkdirs())
                File(dir, "d5_${locale}_shortcut_geometry.txt").writeText(measurements.joinToString("\n", postfix = "\n"))
            }
            try {
                runAndroidComposeUiTest<CleanChatActivity> {
                    for ((request, expected) in listOf(
                        ActivityInfo.SCREEN_ORIENTATION_PORTRAIT to Configuration.ORIENTATION_PORTRAIT,
                        ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE to Configuration.ORIENTATION_LANDSCAPE,
                        ActivityInfo.SCREEN_ORIENTATION_PORTRAIT to Configuration.ORIENTATION_PORTRAIT
                    )) {
                        runOnUiThread { checkNotNull(activity).requestedOrientation = request }
                        waitUntil(timeoutMillis = 10_000) {
                            activity?.resources?.configuration?.let {
                                it.orientation == expected && it.fontScale >= 1.59f &&
                                    it.locales[0].language == locale
                            } == true
                        }
                        val suffix = if (expected == Configuration.ORIENTATION_LANDSCAPE) "landscape" else "portrait"
                        val configuration = checkNotNull(activity).resources.configuration
                        assertTrue("Display configuration disagrees with orientation",
                            if (expected == Configuration.ORIENTATION_LANDSCAPE)
                                configuration.screenWidthDp > configuration.screenHeightDp
                            else configuration.screenWidthDp < configuration.screenHeightDp)
                        onNodeWithTag("eagle-command-home").assertIsDisplayed()
                        onNodeWithTag("eagle-primary-voice").performScrollTo().assertIsDisplayed().assertHasClickAction()
                        val shortcuts = listOf(
                            "photos" to R.string.eagle_action_photos,
                            "search" to R.string.eagle_action_search,
                            "jobs" to R.string.eagle_action_jobs,
                            "quiz" to R.string.eagle_action_quiz
                        )
                        for ((name, res) in shortcuts) {
                            val label = checkNotNull(activity).getString(res)
                            val button = if (name == "photos") onNodeWithTag("eagle-photo-workspace")
                                else onNode(hasText(label) and hasClickAction())
                            button.performScrollTo().assertIsDisplayed().assertHasClickAction().assertIsEnabled()
                            val title = onNode(hasText(label) and !hasClickAction(), useUnmergedTree = true)
                            val textLayouts = mutableListOf<TextLayoutResult>()
                            title.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(textLayouts) }
                            val viewport = onNodeWithTag("eagle-command-home").getBoundsInRoot()
                            val cardFull = button.getUnclippedBoundsInRoot()
                            val cardVisible = button.getBoundsInRoot()
                            val titleFull = title.getUnclippedBoundsInRoot()
                            val titleVisible = title.getBoundsInRoot()
                            val layout = textLayouts.single()
                            val lastOffset = layout.layoutInput.text.length - 1
                            val lastGlyph = layout.getBoundingBox(lastOffset)
                            // RTL start-aligned paragraph lines are reported in the paragraph's
                            // full width, not the narrower semantics node drawn on screen.
                            fun lineOrigin(line: Int): Float =
                                if (layout.getParagraphDirection(layout.getLineStart(line)) == ResolvedTextDirection.Rtl)
                                    (layout.multiParagraph.width - layout.size.width).coerceAtLeast(0f)
                                else 0f
                            val lastOrigin = lineOrigin(layout.lineCount - 1)
                            val ink = renderedInk(title.captureToImage())
                            val control = portraitInk[name]
                            if (control == null && expected == Configuration.ORIENTATION_PORTRAIT) {
                                portraitInk[name] = ink
                            }
                            val rasterMatches = ink.count > 0 && (control == null ||
                                abs(ink.width - control.width) <= 2 && abs(ink.height - control.height) <= 2 &&
                                abs(ink.count - control.count) <= control.count / 10 + 2)
                            val textFits = !layout.didOverflowHeight &&
                                layout.getLineEnd(layout.lineCount - 1, visibleEnd = true) == lastOffset + 1 &&
                                lastGlyph.left - lastOrigin >= -1f && lastGlyph.right - lastOrigin <= layout.size.width + 1f &&
                                lastGlyph.top >= -1f && lastGlyph.bottom <= layout.size.height + 1f &&
                                (0 until layout.lineCount).all { line ->
                                    val origin = lineOrigin(line)
                                    !layout.isLineEllipsized(line) && layout.getLineLeft(line) - origin >= -1f &&
                                        layout.getLineRight(line) - origin <= layout.size.width + 1f
                                }
                            val sample = "$locale $suffix ${configuration.screenWidthDp}x${configuration.screenHeightDp}dp " +
                                "font=${configuration.fontScale} $name viewport=$viewport " +
                                "cardFull=$cardFull cardVisible=$cardVisible titleFull=$titleFull titleVisible=$titleVisible textFits=$textFits rawOverflow=${layout.hasVisualOverflow} " +
                                "layoutSize=${layout.size} lastGlyph=$lastGlyph paragraphWidth=${layout.multiParagraph.width} " +
                                "glyphOrigin=$lastOrigin rasterMatches=$rasterMatches ink=$ink control=$control"
                            measurements += sample
                            if (!sameBounds(cardFull, cardVisible) || !containsBounds(viewport, cardFull) ||
                                !sameBounds(titleFull, titleVisible) || !containsBounds(viewport, titleFull) || !textFits || !rasterMatches
                            ) clipped += sample
                            if (expected == Configuration.ORIENTATION_LANDSCAPE) {
                                EmulatorEvidence.begin("d5_${locale}_landscape")
                                EmulatorEvidence.capturePixels("shortcut_$name", onRoot().captureToImage().asAndroidBitmap())
                            }
                        }
                        for (tag in listOf("mute", "write", "mic", "files", "tasks")) {
                            val target = onNodeWithTag("eagle-dock-$tag").assertIsDisplayed().assertHasClickAction()
                            val bounds = target.getUnclippedBoundsInRoot()
                            assertTrue("Touch size under 48dp for $tag",
                                bounds.bottom - bounds.top >= 48.dp && bounds.right - bounds.left >= 48.dp)
                            measurements += "$locale $suffix dock-$tag bounds=$bounds"
                        }
                        val history = checkNotNull(activity).getString(R.string.eagle_top_history)
                        val settings = checkNotNull(activity).getString(R.string.eagle_top_settings)
                        val historyButton = onNodeWithContentDescription(history).assertIsDisplayed()
                        val historyBounds = historyButton.getUnclippedBoundsInRoot()
                        val settingsBounds = onNodeWithContentDescription(settings).assertIsDisplayed().getUnclippedBoundsInRoot()
                        assertTrue("Top bar is not in expected reading order for $locale",
                            if (locale == "ar") historyBounds.left >= settingsBounds.right
                            else historyBounds.right <= settingsBounds.left)
                        EmulatorEvidence.begin("d5_${locale}_$suffix")
                        EmulatorEvidence.capturePixels("home", onRoot().captureToImage().asAndroidBitmap())
                        historyButton.performClick()
                        val title = checkNotNull(activity).getString(R.string.eagle_history_title)
                        onNode(hasText(title) and hasAnyAncestor(isDialog())).assertIsDisplayed()
                        onNodeWithText(checkNotNull(activity).getString(R.string.eagle_history_search), useUnmergedTree = true)
                            .assertIsDisplayed()
                        onNode(hasText(checkNotNull(activity).getString(R.string.eagle_history_close)) and hasClickAction())
                            .assertIsDisplayed()
                        EmulatorEvidence.capturePixels("history", onNode(isDialog()).captureToImage().asAndroidBitmap())
                        onNode(hasText(checkNotNull(activity).getString(R.string.eagle_history_close)) and hasClickAction()).performClick()
                        assertEquals(expected, checkNotNull(activity).resources.configuration.orientation)
                    }
                }
            } finally {
                saveMeasurements()
            }
            assertTrue("Shortcuts or titles clipped after scrolling:\n" + clipped.joinToString("\n"), clipped.isEmpty())
        } finally {
            manager.applicationLocales = previousLocales
            if (previousScale == "null") shell("settings delete system font_scale")
            else shell("settings put system font_scale ${previousScale.toFloat()}")
        }
    }
    private data class InkExtent(val width: Int, val height: Int, val count: Int)

    private fun renderedInk(bitmap: ImageBitmap): InkExtent {
        val pixels = bitmap.toPixelMap()
        var left = pixels.width
        var right = -1
        var top = pixels.height
        var bottom = -1
        var count = 0
        for (y in 0 until pixels.height) for (x in 0 until pixels.width) {
            val color = pixels[x, y]
            // The light label is isolated by its own screenshot, against the dark tile.
            if (color.red >= .55f && color.green >= .55f && color.blue >= .55f) {
                left = minOf(left, x)
                right = maxOf(right, x)
                top = minOf(top, y)
                bottom = maxOf(bottom, y)
                count++
            }
        }
        return if (count == 0) InkExtent(0, 0, 0) else InkExtent(right - left + 1, bottom - top + 1, count)
    }

    // Sub-dp rounding is tolerated, but a clipped line or touch area is not.
    private fun containsBounds(outer: DpRect, inner: DpRect): Boolean {
        val tolerance = 0.5.dp
        return inner.right > inner.left && inner.bottom > inner.top &&
            outer.left <= inner.left + tolerance && outer.top <= inner.top + tolerance &&
            outer.right + tolerance >= inner.right && outer.bottom + tolerance >= inner.bottom
    }

    private fun sameBounds(first: DpRect, second: DpRect): Boolean =
        containsBounds(first, second) && containsBounds(second, first)
}
