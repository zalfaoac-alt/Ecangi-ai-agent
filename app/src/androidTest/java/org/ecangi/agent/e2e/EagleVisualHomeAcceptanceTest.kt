package org.ecangi.agent.e2e

import android.content.res.Configuration
import androidx.activity.compose.setContent
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import java.util.Locale
import org.ecangi.agent.cleanv2.components.ChatInputBar
import org.ecangi.agent.cleanv2.components.ComposerActionDock
import org.ecangi.agent.cleanv2.components.ComposerDockActions
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import org.ecangi.agent.cleanv2.components.HomeVoiceClusterLayout
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.ecangi.agent.cleanv2.CleanChatActivity
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class EagleVisualHomeAcceptanceTest : InstrumentationBase() {
    @get:Rule(order = 2) val compose = createAndroidComposeRule<CleanChatActivity>()

    @Test fun opensOnNavyWorkspaceWithRealVoiceAndPhotoEntryPoints() {
        compose.onNodeWithTag("eagle-navy-gradient").assertIsDisplayed()
        compose.onNodeWithTag("eagle-command-home").assertIsDisplayed()
        assertMinimumTarget(compose.onNodeWithTag("eagle-primary-voice"))
        compose.onNodeWithTag("eagle-quick-actions").assertIsDisplayed()
        listOf("Search", "Jobs", "Make a quiz").forEach { name ->
            assertMinimumTarget(compose.onNode(hasText(name) and hasClickAction()))
        }
        assertMinimumTarget(compose.onNodeWithTag("eagle-photo-workspace"))
        compose.onNodeWithText("Search", ignoreCase = false).assertIsDisplayed().performClick()
        compose.onNode(hasSetTextAction()).assertTextContains("Search for", substring = true)
        EmulatorEvidence.capturePixels("eagle_navy_home_and_actions", compose.onRoot().captureToImage().asAndroidBitmap())
        compose.onNodeWithTag("eagle-photo-workspace").performClick()
        compose.onNodeWithTag("eagle-photo-preview-pick").assertIsDisplayed()
    }
    @Test fun composerActionsAndSafetyNoticeFollowTheScreenLocale() {
        data class Example(val tag: String, val action: String, val hint: String, val notice: String)
        val examples = listOf(
            Example("en", "Run in background", "Message Eagle...", "Eagle can make mistakes. Check important info."),
            Example("ar", "تشغيل في الخلفية", "اكتب إلى إيجل…", "قد يخطئ إيجل. تحقّق من المعلومات المهمة."),
            Example("fr", "Exécuter en arrière-plan", "Écrire à Eagle…", "Eagle peut se tromper. Vérifiez les informations importantes.")
        )
        var draft by mutableStateOf("")
        var selected by mutableStateOf(examples.first())
        var backgroundClicks = 0
        compose.runOnUiThread {
            compose.activity.setContent {
                val context = compose.activity
                val config = Configuration(context.resources.configuration).apply {
                    setLocale(Locale.forLanguageTag(selected.tag))
                }
                val localized = context.createConfigurationContext(config)
                CompositionLocalProvider(LocalContext provides localized, LocalConfiguration provides config) {
                    ChatInputBar(draft, { draft = it }, false, {}, {}, {}, {},
                        onBackgroundTask = { backgroundClicks++ })
                }
            }
        }
        examples.forEachIndexed { index, example ->
            compose.runOnIdle { selected = example; draft = "" }
            compose.onNodeWithText(example.hint).assertIsDisplayed()
            compose.onNodeWithText(example.notice).assertIsDisplayed()
            compose.runOnIdle { draft = "seed" }
            compose.onNode(hasText(example.action) and hasClickAction()).assertIsDisplayed()
                .performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick) { check(it()) }
            compose.runOnIdle { org.junit.Assert.assertEquals(index + 1, backgroundClicks) }
        }
    }

    @Test fun referenceDockShowsTheFiveNativeControlsAndFocussesTheComposer() {
        compose.onNodeWithTag("eagle-composer-dock").assertIsDisplayed()
        listOf("mute", "write", "mic", "files", "tasks").forEach { action ->
            assertMinimumTarget(compose.onNodeWithTag("eagle-dock-$action"))
        }
        val mute = compose.onNodeWithTag("eagle-dock-mute")
        val label = compose.activity.getString(org.ecangi.agent.R.string.eagle_mute_output)
        val unmute = compose.activity.getString(org.ecangi.agent.R.string.eagle_unmute_output)
        val initiallyMuted = compose.onAllNodesWithContentDescription(unmute).fetchSemanticsNodes().isNotEmpty()
        mute.performClick()
        compose.onNodeWithContentDescription(if (initiallyMuted) label else unmute).assertIsDisplayed()
        mute.performClick()
        compose.onNodeWithContentDescription(if (initiallyMuted) unmute else label).assertIsDisplayed()
        EmulatorEvidence.capturePixels("reference_action_dock", compose.onRoot().captureToImage().asAndroidBitmap())
        compose.onNodeWithTag("eagle-dock-write").performClick()
        compose.onNode(hasSetTextAction()).assertIsFocused()
    }

    @Test fun approvalBlocksNewDockActionsButKeepsMuteAndVoiceStopAvailable() {
        var started = 0
        var muted = 0
        var stopped = 0
        var talking by mutableStateOf(false)
        compose.runOnUiThread {
            compose.activity.setContent {
                ComposerActionDock(ComposerDockActions(false, { muted++ }, true, 1) { started++ },
                    false, talking, { if (talking) stopped++ else started++ },
                    onAttach = { started++ }, onWrite = { started++ })
            }
        }
        listOf("write", "mic", "files", "tasks").forEach {
            compose.onNodeWithTag("eagle-dock-$it").assertIsNotEnabled()
        }
        compose.onNodeWithTag("eagle-dock-mute").assertIsEnabled().performClick()
        compose.runOnIdle { talking = true }
        compose.onNodeWithTag("eagle-dock-mic").assertIsEnabled().performClick()
        compose.runOnIdle { assertTrue(started == 0 && muted == 1 && stopped == 1) }
    }

    @Test fun narrowWorkspaceKeepsTheAvatarClearOfTheMicrophone() {
        compose.runOnUiThread {
            compose.activity.setContent {
                Box(Modifier.width(260.dp)) {
                    HomeVoiceClusterLayout(
                        portrait = { modifier -> Box(modifier.size(98.dp).testTag("fixture-portrait")) },
                        microphone = { Box(Modifier.size(100.dp).testTag("fixture-microphone")) }
                    )
                }
            }
        }
        val mic = compose.onNodeWithTag("fixture-microphone").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val portrait = compose.onNodeWithTag("fixture-portrait").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertTrue("portrait must not cover the primary microphone", portrait.top >= mic.bottom)
    }

    private fun assertMinimumTarget(target: SemanticsNodeInteraction) {
        val size = target.assertIsDisplayed().assertHasClickAction().fetchSemanticsNode().size
        val minPx = (48 * compose.activity.resources.displayMetrics.density).toInt()
        assertTrue("Expected at least 48dp for both touch dimensions, found ${size.width}x${size.height}px",
            size.width >= minPx && size.height >= minPx)
    }
}
