package org.ecangi.agent.e2e

import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.ecangi.agent.cleanv2.CleanChatActivity
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class EagleVisualHomeAcceptanceTest : InstrumentationBase() {
    @get:Rule(order = 2) val compose = createAndroidComposeRule<CleanChatActivity>()

    @Test fun opensOnNavyWorkspaceWithRealVoiceAndPhotoEntryPoints() {
        compose.onNodeWithTag("eagle-navy-gradient").assertIsDisplayed()
        compose.onNodeWithTag("eagle-command-home").assertIsDisplayed()
        compose.onNodeWithTag("eagle-primary-voice").assertIsDisplayed().assertHasClickAction()
            .assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
        compose.onNodeWithTag("eagle-quick-actions").assertIsDisplayed()
        listOf("Search", "Jobs", "Make a quiz").forEach { name ->
            compose.onNode(hasText(name) and hasClickAction()).assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
        }
        compose.onNodeWithTag("eagle-photo-workspace").assertIsDisplayed().assertHasClickAction()
        compose.onNodeWithText("Search", ignoreCase = false).assertIsDisplayed().performClick()
        compose.onNode(hasSetTextAction()).assertTextContains("Search for", substring = true)
        EmulatorEvidence.capturePixels("eagle_navy_home_and_actions", compose.onRoot().captureToImage().asAndroidBitmap())
        compose.onNodeWithTag("eagle-photo-workspace").performClick()
        compose.onNodeWithTag("eagle-photo-preview-pick").assertIsDisplayed()
    }
}
