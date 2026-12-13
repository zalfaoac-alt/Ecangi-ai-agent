package org.ecangi.agent.e2e

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.ecangi.agent.cleanv2.CleanChatActivity
import org.ecangi.agent.cleanv2.TtsManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Tests the actual drawer and Android TTS adapter's muted admission path, not acoustic performance. */
@RunWith(AndroidJUnit4::class)
class VoiceOutputMuteAcceptanceTest : InstrumentationBase() {
    @get:Rule(order = 2) val compose = createAndroidComposeRule<CleanChatActivity>()
    private fun openMuteControl(): androidx.compose.ui.test.SemanticsNodeInteraction {
        compose.onNodeWithTag("eagle-menu").assertIsDisplayed().performClick()
        return compose.onNodeWithTag("drawer-voice").assertIsDisplayed()
    }


    @Test fun muteIsSharedBySpeechOwnersAndSurvivesActivityRecreationWithoutReplaying() {
        lateinit var alternateOwner: TtsManager
        var originallyMuted = false
        var started = 0
        val completions = mutableListOf<Boolean>()
        compose.runOnIdle {
            alternateOwner = TtsManager(compose.activity.applicationContext)
            originallyMuted = alternateOwner.outputMuted.value
        }
        try {
            if (!originallyMuted) openMuteControl().assertIsOff().performClick()
            openMuteControl().assertIsOn()
            androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
                .sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
            compose.runOnIdle {
                assertTrue(alternateOwner.outputMuted.value)
                alternateOwner.speak("A silent test utterance.", onStart = { started++ }) { completions += it }
                assertEquals(0, started)
                assertEquals(listOf(false), completions)
            }
            compose.activityRule.scenario.recreate()
            compose.waitForIdle()
            openMuteControl().assertIsOn().performClick()
            openMuteControl().assertIsOff()
            compose.runOnIdle {
                assertFalse(alternateOwner.outputMuted.value)
                assertEquals(0, started)
                assertEquals(listOf(false), completions)
            }
        } finally {
            compose.runOnIdle {
                if (alternateOwner.outputMuted.value != originallyMuted) alternateOwner.toggleOutputMuted()
                alternateOwner.shutdown()
            }
        }
    }
}
