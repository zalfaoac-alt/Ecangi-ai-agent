package org.ecangi.agent.e2e

import android.app.LocaleManager
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
import android.os.ParcelFileDescriptor
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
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
                    onNodeWithTag("eagle-photo-workspace").performScrollTo().assertIsDisplayed().assertHasClickAction()
                    listOf(R.string.eagle_action_search, R.string.eagle_action_jobs, R.string.eagle_action_quiz)
                        .forEach { res ->
                            val label = checkNotNull(activity).getString(res)
                            onNode(hasText(label) and hasClickAction()).performScrollTo().assertIsDisplayed().assertIsEnabled()
                        }
                    for (tag in listOf("mute", "write", "mic", "files", "tasks")) {
                        val target = onNodeWithTag("eagle-dock-$tag").assertIsDisplayed().assertHasClickAction()
                        val bounds = target.getUnclippedBoundsInRoot()
                        assertTrue("Touch height under 48dp for $tag", bounds.bottom - bounds.top >= 48.dp)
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
            manager.applicationLocales = previousLocales
            if (previousScale == "null") shell("settings delete system font_scale")
            else shell("settings put system font_scale ${previousScale.toFloat()}")
        }
    }
}
