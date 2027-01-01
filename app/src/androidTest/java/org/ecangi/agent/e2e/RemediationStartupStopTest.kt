package org.ecangi.agent.e2e

import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.assertIsDisplayed
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.ecangi.agent.cleanv2.ChatTurn
import org.ecangi.agent.cleanv2.CleanChatActivity
import org.ecangi.agent.iaaa.DenyAllAuthorizations
import org.ecangi.agent.iaaa.SovereignMemory
import org.ecangi.agent.iaaa.MemoryStore
import org.ecangi.agent.iaaa.screen.ScreenPolicy
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class RemediationStartupStopTest : InstrumentationBase() {
    @get:Rule(order = 2) val compose = createAndroidComposeRule<CleanChatActivity>()

    @Test fun actualLauncherShowsAChatControl() {
        compose.onNodeWithText("Message Eagle...").assertIsDisplayed()
        EmulatorEvidence.capture("remediation_launcher_ready")
    }

    @Test fun stoppedChatCannotPrepareAnAttachment() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val memory = SovereignMemory(MemoryStore(File(context.cacheDir, "remediation-stop-test.json")))
        var invoked = false
        ScreenPolicy.stopAll()
        try {
            val result = runCatching {
                ChatTurn.run(context, memory, DenyAllAuthorizations(), "Inspect test attachment", emptyList()) {
                    invoked = true
                    error("No actual attachment or provider can be used in this test")
                }
            }
            assertFalse(invoked)
            assertTrue(result.exceptionOrNull() is CancellationException)
        } finally {
            ScreenPolicy.resume(byOwner = true)
        }
    }
}
