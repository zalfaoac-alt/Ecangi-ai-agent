package org.ecangi.agent.cleanv2.components

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.ecangi.agent.R
import org.ecangi.agent.iaaa.provider.BackupModel
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ProviderFlexibilityAcceptanceTest {
    @get:Rule val compose = createComposeRule()

    @Test fun choosingAPresetOnlyFillsTheFormAndNeverActivatesAProvider() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val store = BackupModel.Store(context)
        val before = store.read()
        compose.setContent { MaterialTheme { independenceEntry() } }
        compose.onNodeWithText(context.getString(R.string.independence_title), substring = true).performClick()
        compose.onNodeWithText(context.getString(R.string.independence_presets)).performScrollTo().performClick()
        compose.onNodeWithText("Together AI").performClick()
        compose.onNodeWithText("https://api.together.ai/v1").performScrollTo().assertIsDisplayed()
        assertEquals(before, store.read())
    }
}
