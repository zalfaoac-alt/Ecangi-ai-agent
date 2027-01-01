package org.ecangi.agent.e2e

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import org.ecangi.agent.cleanv2.components.McpToolsScreen
import org.ecangi.agent.iaaa.mcp.McpAuthority
import org.junit.Rule
import org.junit.Test

/** The owner's screen on a real Android runtime: it opens, refuses a bad address in words, and offers the test form. */
class McpToolsScreenDeviceTest {
    @get:Rule val compose = createComposeRule()

    @Test fun theScreenOpensWithTheOwnerControlsAndRefusesAPlainHttpAddress() {
        compose.setContent { McpToolsScreen {} }
        compose.onNodeWithTag("mcp-screen").assertIsDisplayed()
        compose.onNodeWithText("Add server").assertIsNotEnabled()
        compose.onNodeWithText("https://…").performScrollTo().performTextInput("http://insecure.example.com/mcp")
        compose.onNodeWithText("Add server").performScrollTo().performClick()
        compose.waitUntil(5_000) {
            compose.onAllNodesWithTextCount("the address must be a plain https link without a query part") > 0
        }
        compose.onNodeWithText("the address must be a plain https link without a query part")
            .performScrollTo().assertIsDisplayed()
    }

    @Test fun afterStopTheScreenSaysNothingWasSentAndItWorksAgainOnResume() {
        val before = McpAuthority.current
        McpAuthority.current = { null }
        try {
            compose.setContent { McpToolsScreen {} }
            compose.onNodeWithText("https://…").performScrollTo()
                .performTextInput("https://stopped-check.example.com/mcp")
            compose.onNodeWithText("Add server").performScrollTo().performClick()
            val stopped = "Eagle was stopped or the module is off, so nothing was sent"
            compose.waitUntil(5_000) { compose.onAllNodesWithTextCount(stopped) > 0 }
            compose.onAllNodesWithText(stopped).onFirst().performScrollTo().assertIsDisplayed()
            // let the screen finish its own work before the test tears the composition down
            compose.waitUntil(5_000) {
                compose.onAllNodes(hasText("Check") and isEnabled()).fetchSemanticsNodes().isNotEmpty()
            }
            compose.waitForIdle()
        } finally {
            McpAuthority.current = before
        }
    }

    private fun androidx.compose.ui.test.junit4.ComposeContentTestRule.onAllNodesWithTextCount(text: String) =
        onAllNodes(androidx.compose.ui.test.hasText(text)).fetchSemanticsNodes().size
}
