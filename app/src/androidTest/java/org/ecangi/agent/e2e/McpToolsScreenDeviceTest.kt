package org.ecangi.agent.e2e

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import org.ecangi.agent.cleanv2.components.McpToolsScreen
import org.junit.Rule
import org.junit.Test

/** The owner's screen on a real Android runtime: it opens, refuses a bad address in words, and offers the test form. */
class McpToolsScreenDeviceTest {
    @get:Rule val compose = createComposeRule()

    @Test fun theScreenOpensWithTheOwnerControlsAndRefusesAPlainHttpAddress() {
        compose.setContent { McpToolsScreen {} }
        compose.onNodeWithTag("mcp-screen").assertIsDisplayed()
        compose.onNodeWithText("Add server").assertIsNotEnabled()
        compose.onNodeWithText("https://…").performTextInput("http://insecure.example.com/mcp")
        compose.onNodeWithText("Add server").performClick()
        compose.waitUntil(5_000) {
            compose.onAllNodesWithTextCount("the address must be a plain https link") > 0
        }
        compose.onNodeWithText("the address must be a plain https link").assertIsDisplayed()
    }

    private fun androidx.compose.ui.test.junit4.ComposeContentTestRule.onAllNodesWithTextCount(text: String) =
        onAllNodes(androidx.compose.ui.test.hasText(text)).fetchSemanticsNodes().size
}
