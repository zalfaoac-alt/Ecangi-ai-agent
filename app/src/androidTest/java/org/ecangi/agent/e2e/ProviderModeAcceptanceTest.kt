package org.ecangi.agent.e2e

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.ecangi.agent.R
import org.ecangi.agent.cleanv2.CleanChatActivity
import org.ecangi.agent.iaaa.provider.FreeProviderPolicy
import org.ecangi.agent.iaaa.provider.ProviderMode
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** His button in the chat, on a real screen. */
@RunWith(AndroidJUnit4::class)
class ProviderModeAcceptanceTest : InstrumentationBase() {
    @get:org.junit.Rule(order = 2) val compose = createAndroidComposeRule<CleanChatActivity>()
    private val policy = FreeProviderPolicy(InstrumentationRegistry.getInstrumentation().targetContext)

    @After fun reset() = policy.choose(ProviderMode.AUTO)

    @Test fun heChoosesWhoAnswersAndTheChoiceIsKept() {
        fun text(id: Int) = compose.activity.getString(id)
        compose.onNodeWithTag("provider-mode").assertIsDisplayed().performClick()
        EmulatorEvidence.capture("provider_mode_menu")
        compose.onNodeWithTag("mode-FREE").assertIsEnabled()
        compose.onNodeWithText(text(R.string.provider_mode_free_missing)).assertIsDisplayed()
        compose.onNodeWithTag("mode-PAID").performClick()
        compose.waitForIdle()
        assertEquals(ProviderMode.PAID_ONLY, policy.mode)
        compose.onNodeWithText(text(R.string.provider_mode_paid_only)).assertIsDisplayed()
        compose.activityRule.scenario.recreate()
        compose.waitForIdle()
        compose.onNodeWithText(text(R.string.provider_mode_paid_only)).assertIsDisplayed()
        compose.onNodeWithTag("provider-mode").performClick()
        compose.onNodeWithTag("mode-AUTO").performClick()
        compose.waitForIdle()
        assertEquals(ProviderMode.AUTO, policy.mode)
    }

    /** The key is a dummy; the request must not even leave the phone. */
    @Test fun freeOnlyStopsThePaidPrimaryBeforeAnythingIsSent() = kotlinx.coroutines.runBlocking<Unit> {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
        val key = org.ecangi.agent.GroqKeyStore(app, "deepseek")
        val before = key.read()
        try {
            key.save("dummy-key-of-a-test")
            policy.choose(ProviderMode.FREE_ONLY)
            val sent = runCatching { org.ecangi.agent.iaaa.ModelProviderFactory.primary(app).complete(
                org.json.JSONArray().put(org.json.JSONObject().put("role", "user").put("content", "synthetic")),
                org.json.JSONArray(), "auto") }
            assertEquals(app.getString(R.string.provider_mode_free_only_blocked), sent.exceptionOrNull()?.message)
        } finally { if (before.isBlank()) key.clear() else key.save(before) }
    }
}
