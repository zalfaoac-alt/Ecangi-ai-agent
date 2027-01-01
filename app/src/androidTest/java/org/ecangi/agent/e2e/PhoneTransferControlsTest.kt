package org.ecangi.agent.e2e

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.test.platform.app.InstrumentationRegistry
import org.ecangi.agent.R
import org.ecangi.agent.cleanv2.components.PhoneTransferControls
import org.junit.Rule
import org.junit.Test

class PhoneTransferControlsTest {
    @get:Rule val compose = createComposeRule()
    private fun label(id: Int) = InstrumentationRegistry.getInstrumentation().targetContext.getString(id)

    @Test fun exportNeedsACredentialAndRestoreIsReachable() {
        compose.setContent { PhoneTransferControls() }
        compose.onNodeWithText(label(R.string.move_eagle_phone)).performClick()
        compose.onNodeWithText(label(R.string.transfer_save)).assertIsNotEnabled()
        compose.onNodeWithText(label(R.string.restore_eagle_phone)).performClick()
        compose.onNodeWithText(label(R.string.transfer_open)).assertIsDisplayed().assertIsNotEnabled()
    }

    @Test fun freshInstallEntryOpensTheRestoreAction() {
        compose.setContent { PhoneTransferControls(firstLaunch = true) }
        compose.onNodeWithText(label(R.string.restore_eagle_phone)).performClick()
        compose.onNodeWithText(label(R.string.transfer_open)).assertIsDisplayed().assertIsNotEnabled()
    }
}
