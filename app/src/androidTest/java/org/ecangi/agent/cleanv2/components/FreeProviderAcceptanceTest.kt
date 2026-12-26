package org.ecangi.agent.cleanv2.components

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.ecangi.agent.R
import org.ecangi.agent.iaaa.provider.FreeProviderProfiles
import org.ecangi.agent.iaaa.provider.FreeProviderSlot
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class FreeProviderAcceptanceTest {
    @get:Rule val compose = createComposeRule()

    @Test fun openingFreeProviderDoesNotActivateAndRequiresFreePlanConfirmation() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val profiles = FreeProviderProfiles(app)
        val before = profiles.read(FreeProviderSlot.GROQ)?.model
        compose.setContent { MaterialTheme { independenceEntry() } }
        compose.onNodeWithText(app.getString(R.string.independence_title), substring = true).performClick()
        compose.onNodeWithTag("independence-free").performClick()
        compose.onNodeWithText("Groq ·", substring = true).performScrollTo().performClick()
        compose.onNodeWithText(app.getString(R.string.free_first_plan_warning)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(app.getString(R.string.free_first_save_test)).performScrollTo().assertIsNotEnabled()
        compose.onNodeWithTag("free-plan-confirm").performScrollTo().performClick().assertIsOn()
        compose.onNodeWithTag("free-cost-unverified-dialog").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(app.getString(R.string.free_first_save_test)).performScrollTo().assertIsNotEnabled()
        assertEquals(before, profiles.read(FreeProviderSlot.GROQ)?.model)
    }
}
