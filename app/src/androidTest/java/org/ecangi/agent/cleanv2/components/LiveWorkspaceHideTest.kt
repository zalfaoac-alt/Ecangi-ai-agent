package org.ecangi.agent.cleanv2.components

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.ecangi.agent.iaaa.live.LiveExecutionEvent
import org.ecangi.agent.iaaa.live.LivePhase
import org.ecangi.agent.iaaa.live.LiveTool
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** P6 (owner's build-770 phone test): the workspace panel can be hidden, and comes back for the next request. */
@RunWith(AndroidJUnit4::class)
class LiveWorkspaceHideTest {
    @get:Rule val compose = createComposeRule()

    @Test fun hiddenUntilTheNextRequest() {
        val events = mutableStateOf(listOf(LiveExecutionEvent("turn-1", "c1", LiveTool.SAVE_FILE, LivePhase.OBSERVED, 1L)))
        compose.setContent { LiveWorkspacePanel(events.value) }
        compose.onNodeWithTag("eagle-live-workspace").assertIsDisplayed()
        compose.onNodeWithTag("eagle-live-workspace-hide").performClick()
        compose.onNodeWithTag("eagle-live-workspace").assertDoesNotExist()
        events.value = listOf(LiveExecutionEvent("turn-2", "c2", LiveTool.SAVE_FILE, LivePhase.OBSERVED, 2L))
        compose.onNodeWithTag("eagle-live-workspace").assertIsDisplayed()
    }

    @Test fun aPendingApprovalCannotBeHidden() {
        compose.setContent {
            LiveWorkspacePanel(listOf(LiveExecutionEvent("t", "c", LiveTool.SAVE_FILE, LivePhase.WAITING_APPROVAL, 1L)), approvalDialogOpen = true)
        }
        compose.onNodeWithTag("eagle-live-workspace").assertIsDisplayed()
    }
}
