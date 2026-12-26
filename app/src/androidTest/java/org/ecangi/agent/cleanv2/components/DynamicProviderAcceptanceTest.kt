package org.ecangi.agent.cleanv2.components

import org.ecangi.agent.iaaa.provider.list

import org.ecangi.agent.iaaa.provider.get

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.ecangi.agent.R
import org.ecangi.agent.iaaa.provider.DynamicProviderRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DynamicProviderAcceptanceTest {
    @get:Rule val compose = createComposeRule()

    @Test fun arbitraryProviderCanBeSavedOfflineDisabledAndRemovedWithoutQualification() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val store = DynamicProviderRegistry(context)
        val name = "Unlisted test " + java.util.UUID.randomUUID().toString()
        val before = store.list().map { it.id }.toSet()
        try {
            compose.setContent { MaterialTheme { independenceEntry() } }
            compose.onNodeWithText(context.getString(R.string.independence_title), substring = true).performClick()
            compose.onNodeWithTag("independence-others").performClick()
            compose.onNodeWithTag("dynamic-add").performScrollTo().performClick()
            compose.onNodeWithTag("dynamic-name").performScrollTo().performTextInput(name)
            compose.onNodeWithTag("dynamic-url").performScrollTo().performTextInput("https://arbitrary.invalid/v1")
            compose.onNodeWithTag("dynamic-model").performScrollTo().performTextInput("custom/model")
            compose.onNodeWithTag("dynamic-key").performScrollTo().performTextInput("synthetic-key")
            compose.onNodeWithTag("dynamic-save").performScrollTo().performClick()
            compose.waitForIdle()
            val saved = store.list().single { it.id !in before }
            assertEquals(name, saved.model.name)
            assertEquals("https://arbitrary.invalid/v1", saved.model.baseUrl)
            assertFalse(saved.eligible)
            compose.onNodeWithTag("dynamic-qualify").performScrollTo().assertIsNotEnabled()
            compose.onNodeWithTag("dynamic-toggle").performScrollTo().performClick()
            assertFalse(store.get(saved.id)!!.enabled)
            compose.onNodeWithTag("dynamic-remove").performScrollTo().performClick()
            compose.onNodeWithTag("dynamic-confirm-remove").performClick()
            assertNull(store.get(saved.id))
        } finally {
            store.list().filter { it.id !in before }.forEach { store.remove(it.id) }
        }
    }
}
