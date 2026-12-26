package org.ecangi.agent.e2e

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.ecangi.agent.cleanv2.TextSize
import org.ecangi.agent.cleanv2.components.EaglePalette
import org.ecangi.agent.cleanv2.components.EagleVisualTheme
import org.ecangi.agent.cleanv2.components.SettingsPart
import org.ecangi.agent.cleanv2.components.ThemeChoice
import org.ecangi.agent.cleanv2.components.settingsScreen
import org.ecangi.agent.iaaa.screen.FloatingButtons
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** UI-05 to 07, 09, 11, 13: one settings screen, in his colours and his text size, dialogs included. */
@RunWith(AndroidJUnit4::class)
class SettingsScreenAcceptanceTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val app: Context get() = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext

    @After fun asItWas() = compose.runOnUiThread {
        TextSize.set(app, 1f); ThemeChoice.set(app, ThemeChoice.Mode.PHONE)
    }

    private fun open() {
        compose.setContent { EagleVisualTheme { settingsScreen { } } }
        compose.onNodeWithTag("eagle-settings").assertIsDisplayed()
    }

    @Test fun everySettingIsInOneScreenUnderItsHeading() {
        open()
        SettingsPart.entries.forEach { part ->
            compose.onNodeWithTag(part.tag).performScrollTo()
                .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
        }
        listOf("drawer-language", "drawer-theme", "drawer-text-size", "drawer-clock", "drawer-dates", "drawer-numbers",
            "drawer-voice", "drawer-notices", "drawer-quiet-hours", "drawer-floating", "drawer-data-places",
            "drawer-strict-local", "settings-lock", "settings-memory", "drawer-phone-transfer", "settings-keys",
            "settings-independence", "drawer-accounts", "settings-modules", "settings-external-tools",
            "settings-proposals", "settings-spending", "settings-health").forEach { tag ->
            compose.onAllNodesWithTag(tag).fetchSemanticsNodes().let { assertEquals("$tag once", 1, it.size) }
            compose.onNodeWithTag(tag).performScrollTo().assertIsDisplayed()
        }
        EmulatorEvidence.capture("settings_screen")
    }

    @Test fun anOnOffChoiceIsASwitchThatChangesAtOnce() {
        val before = FloatingButtons.shown(app)
        FloatingButtons.set(app, false)
        try {
            open()
            val choice = compose.onNodeWithTag("drawer-floating").performScrollTo().assertIsOff()
            choice.assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch))
            choice.performClick().assertIsOn()
            compose.runOnIdle { assertTrue(FloatingButtons.shown(app)) }
        } finally { FloatingButtons.set(app, before) }
    }

    @Test fun lightDarkAndThePhonesOwnChoiceAreFollowedAtOnce() {
        open()
        compose.runOnUiThread { ThemeChoice.set(app, ThemeChoice.Mode.LIGHT) }
        compose.runOnIdle { assertEquals(false, EaglePalette.dark) }
        EmulatorEvidence.capture("settings_light")
        compose.onNodeWithTag("drawer-theme").performScrollTo().performClick()
        compose.runOnIdle { assertEquals(ThemeChoice.Mode.DARK, ThemeChoice.mode); assertEquals(true, EaglePalette.dark) }
        EmulatorEvidence.capture("settings_dark")
        compose.onNodeWithTag("drawer-theme").performClick()
        val night = compose.activity.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK
        compose.runOnIdle { assertEquals(night == android.content.res.Configuration.UI_MODE_NIGHT_YES, EaglePalette.dark) }
    }

    /** UI-09, ACC-06: a dialog is a window of its own; it must be as large as the screen under it. */
    @Test fun hisTextSizeHoldsInsideDialogsToo() {
        fun height(tag: String) = compose.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().size.height
        val shown = mutableStateOf(1)
        compose.setContent { EagleVisualTheme { Column {
            Text("Eagle", Modifier.testTag("page"))
            key(shown.value) {
                AlertDialog({}, confirmButton = {}, text = { Text("Eagle", Modifier.testTag("dialog")) })
            }
        } } }
        val page = height("page"); val dialog = height("dialog")
        compose.runOnUiThread { TextSize.set(compose.activity, TextSize.LEVELS.last()); shown.value++ }
        compose.waitForIdle()
        assertTrue("the page grows", height("page") > page)
        assertTrue("the dialog grows too: $dialog to ${height("dialog")}", height("dialog") > dialog)
    }
}
