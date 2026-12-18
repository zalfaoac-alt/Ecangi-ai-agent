package org.ecangi.agent.e2e

import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.performScrollTo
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

/** Tests the owner's approved side-menu control and the Android TTS muted admission path, not acoustics. */
@RunWith(AndroidJUnit4::class)
class VoiceOutputMuteAcceptanceTest : InstrumentationBase() {
    @get:Rule(order = 2) val compose = createAndroidComposeRule<CleanChatActivity>()
    private fun muteControl() = compose.onNodeWithTag("drawer-voice")
    private fun openMuteControl() {
        compose.onNodeWithTag("eagle-menu").performClick()
        compose.waitForIdle()
        muteControl().performScrollTo()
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
            openMuteControl()
            if (!originallyMuted) {
                muteControl().assertIsSelected().performClick()
                openMuteControl()
            }
            // Drawer selection means voice output is enabled (not muted).
            muteControl().assertIsNotSelected()
            compose.runOnIdle {
                assertTrue(alternateOwner.outputMuted.value)
                alternateOwner.speak("A silent test utterance.", onStart = { started++ }) { completions += it }
                assertEquals(0, started)
                assertEquals(listOf(false), completions)
            }
            compose.activityRule.scenario.recreate()
            compose.waitForIdle()
            openMuteControl()
            muteControl().assertIsNotSelected().performClick()
            openMuteControl()
            muteControl().assertIsSelected()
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
