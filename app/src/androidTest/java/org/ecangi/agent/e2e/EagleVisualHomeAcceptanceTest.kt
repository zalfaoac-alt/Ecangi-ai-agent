package org.ecangi.agent.e2e

import androidx.activity.compose.setContent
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
