package org.ecangi.agent.cleanv2.components

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.semantics.SemanticsProperties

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

    @Test fun manualHostAndPortEditsClearDraftCredentialAndPresetClearsItToo() {
        val context=InstrumentationRegistry.getInstrumentation().targetContext
        compose.setContent { MaterialTheme { independenceEntry() } }
        compose.onNodeWithText(context.getString(R.string.independence_title), substring = true).performClick()
        compose.onNodeWithTag("independence-others").performClick()
        val address=compose.onNodeWithText(context.getString(R.string.independence_url))
        val key=compose.onNodeWithText(context.getString(R.string.independence_key))
        fun enter(url:String) { address.performScrollTo().performTextReplacement(url) }
        fun fill() { key.performScrollTo().performTextReplacement("dummy-key") }
        fun empty() { assertEquals("",key.performScrollTo().fetchSemanticsNode().config[SemanticsProperties.EditableText].text) }
        enter("https://a.example/v1"); fill()
        enter("https://b.example/v1"); empty()
        fill(); enter("https://b.example:8443/v1"); empty()
        fill(); compose.onNodeWithText(context.getString(R.string.independence_presets)).performScrollTo().performClick()
        compose.onNodeWithText("Together AI").performClick(); empty()
    }

    @Test fun choosingAPresetOnlyFillsTheFormAndNeverActivatesAProvider() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val store = BackupModel.Store(context)
        val before = store.read()
        compose.setContent { MaterialTheme { independenceEntry() } }
        compose.onNodeWithText(context.getString(R.string.independence_title), substring = true).performClick()
        compose.onNodeWithTag("independence-others").performClick()
        compose.onNodeWithText(context.getString(R.string.independence_presets)).performScrollTo().performClick()
        compose.onNodeWithText("Together AI").performClick()
        compose.onNodeWithText("https://api.together.ai/v1").performScrollTo().assertIsDisplayed()
        assertEquals(before, store.read())
    }
}
