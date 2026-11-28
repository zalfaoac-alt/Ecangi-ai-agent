package org.ecangi.agent.e2e

import android.Manifest
import android.os.ParcelFileDescriptor
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import org.ecangi.agent.cleanv2.CleanChatActivity
import org.ecangi.agent.cleanv2.SpeechMerge
import org.ecangi.agent.cleanv2.StopController
import org.ecangi.agent.cleanv2.TtsManager
import org.ecangi.agent.cleanv2.VoiceConversation
import org.ecangi.agent.cleanv2.VoiceFocus
import org.ecangi.agent.cleanv2.VoicePlayback
import org.ecangi.agent.cleanv2.VoiceRecognition
import org.ecangi.agent.cleanv2.VoiceResponse
import org.ecangi.agent.cleanv2.VoiceSettings
import org.ecangi.agent.cleanv2.VoiceTurnState
import org.ecangi.agent.cleanv2.VoiceTurnState.Phase
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class VoiceEndToEndTest : InstrumentationBase() {
    @get:Rule(order = 2) val microphone: GrantPermissionRule = GrantPermissionRule.grant(Manifest.permission.RECORD_AUDIO)
    @get:Rule(order = 3) val compose = createAndroidComposeRule<CleanChatActivity>()

    @Test fun emptyComposerEntersAndEndsVoiceMode() {
        val start = compose.onNodeWithContentDescription("Start voice conversation")
        start.assertIsDisplayed().performClick()
        compose.onNodeWithText("إنهاء المحادثة").assertIsDisplayed().performClick()
        start.assertIsDisplayed()
    }

    @Test fun textDraftKeepsSendAndSurvivesBackgroundingFromVoiceMode() {
        compose.onNode(hasSetTextAction()).performTextInput("Voice draft")
        compose.onNodeWithContentDescription("Send").assertIsDisplayed()
        compose.onNodeWithContentDescription("More actions").performClick()
        compose.onNodeWithText("محادثة صوتية").performClick()
        compose.onNodeWithText("إنهاء المحادثة").assertIsDisplayed()
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        compose.onNodeWithText("إنهاء المحادثة").assertDoesNotExist()
        compose.onNodeWithText("Voice draft").assertIsDisplayed()
        compose.onNodeWithContentDescription("Send").assertIsDisplayed()
    }
}

@RunWith(AndroidJUnit4::class)
@OptIn(ExperimentalCoroutinesApi::class)
class VoiceCoordinatorInstrumentationTest {
    @get:Rule val microphone: GrantPermissionRule = GrantPermissionRule.grant(Manifest.permission.RECORD_AUDIO)

    @Test fun stopWhileThinkingCancelsOnlyVoiceAndPreventsRestartFromStaleCallbacks() = withVoice { harness ->
        val unrelated = Job()
        harness.start()
        val stale = harness.recognition.callbacks
        harness.utterance("موعد يوم الجمعة")
        val turn = harness.sent.single().first
        assertEquals(Phase.THINKING, harness.phase)
        val request = Job()
        harness.voice.track(turn, request)
        harness.voice.end()
        assertTrue(request.isCancelled)
        assertTrue(unrelated.isActive)
        stale.final("كلام متأخر")
        harness.time.advanceUntilIdle()
        assertEquals(1, harness.sent.size)
        assertEquals(VoiceTurnState.State.Idle, harness.voice.state.value)
        unrelated.cancel()
    }

    @Test fun duplicateChunksAndInterruptedPlaybackDoNotSubmitOrSpeakAgain() = withVoice { harness ->
        harness.start()
        val utterance = "احسب قياس 12 سم"
        harness.utterance(utterance, duplicate = true)
        val (turn, request) = harness.sent.single()
        assertEquals(utterance, request)
        harness.voice.answered(turn, answer())
        harness.playback.start()
        assertEquals(Phase.SPEAKING, harness.phase)
        harness.voice.end()
        harness.playback.finish(false)
        assertEquals(VoiceTurnState.State.Idle, harness.voice.state.value)
        assertEquals(1, harness.recognition.starts)
        assertEquals(1, harness.playback.plays)
    }

    @Test fun focusLossOnlyAllowsExplicitRecoveryAndOldUtteranceCannotFinishNewTurn() = withVoice { harness ->
        harness.start()
        harness.utterance("مرحبا يا إيجل")
        harness.voice.answered(harness.sent.single().first, answer())
        harness.playback.start()
        harness.loseFocus()
        assertEquals(Phase.ERROR, harness.phase)
        harness.playback.finish(false)
        assertEquals(1, harness.recognition.starts)
        harness.voice.muteOrResume()
        assertEquals(Phase.LISTENING, harness.phase)
        assertEquals(2, harness.recognition.starts)
    }

    @Test fun partialAudioIsNeverSubmittedAndRetryOnlyStartsListening() = withVoice { harness ->
        harness.start()
        harness.recognition.callbacks.partial("ابعث المبلغ")
        harness.recognition.callbacks.failure(9)
        harness.time.advanceUntilIdle()
        assertTrue(harness.sent.isEmpty())
        assertEquals(Phase.ERROR, harness.phase)
        harness.voice.muteOrResume()
        assertEquals(Phase.LISTENING, harness.phase)
        assertTrue(harness.sent.isEmpty())
    }

    @Test fun repeatedMuteUnmuteAndEndLeaveMicrophoneIdle() = withVoice { harness ->
        repeat(5) {
            harness.start()
            harness.voice.muteOrResume()
            assertEquals(Phase.MUTED, harness.phase)
            harness.voice.muteOrResume()
            assertEquals(Phase.LISTENING, harness.phase)
            harness.voice.end()
            harness.voice.end()
            assertEquals(VoiceTurnState.State.Idle, harness.voice.state.value)
            assertFalse(harness.recognition.active)
        }
    }

    private fun withVoice(block: (Harness) -> Unit) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        var result: Result<Unit>? = null
        instrumentation.runOnMainSync {
            result = runCatching { onMain(block) }
        }
        checkNotNull(result).getOrThrow()
    }

    private fun onMain(block: (Harness) -> Unit) {
            val instrumentation = InstrumentationRegistry.getInstrumentation()
            val context = instrumentation.targetContext.applicationContext
            val cutIn = VoiceSettings.cutIn(context)
            VoiceSettings.setCutIn(context, false)
            val tts = TtsManager(context)
            val time = TestCoroutineScheduler()
            val root = SupervisorJob()
            val recognition = Recognition()
            val playback = Playback()
            var loseFocus: () -> Unit = {}
            val voice = VoiceConversation(context, CoroutineScope(root + StandardTestDispatcher(time)), StopController(),
                tts, recognition, playback, { time.currentTime }, focusFactory = { onLoss ->
                    loseFocus = onLoss
                    object : VoiceFocus.Control {
                        override fun acquire() = true
                        override fun release() {}
                    }
                })
            try {
                block(Harness(voice, recognition, playback, time) { loseFocus() })
            } finally {
                voice.end()
                root.cancel()
                tts.shutdown()
                VoiceSettings.setCutIn(context, cutIn)
            }
    }

    private fun answer() = VoiceResponse.prepare("القيمة 12 سم.", VoiceSettings.Language.LEBANESE, false)

    private class Harness(val voice: VoiceConversation, val recognition: Recognition, val playback: Playback,
                          val time: TestCoroutineScheduler, val loseFocus: () -> Unit) {
        val sent = mutableListOf<Pair<VoiceTurnState.Turn, String>>()
        val phase get() = (voice.state.value as? VoiceTurnState.State.Active)?.phase

        fun start() = assertTrue(voice.start { turn, text -> sent += turn to text })

        fun utterance(text: String, duplicate: Boolean = false) {
            recognition.callbacks.speaking(true)
            recognition.callbacks.speaking(false)
            recognition.callbacks.final(text)
            if (duplicate) recognition.callbacks.final(text)
            time.advanceTimeBy(SpeechMerge.waitFor(text) + 1)
            time.runCurrent()
        }
    }

    private class Recognition : VoiceRecognition {
        lateinit var callbacks: VoiceRecognition.Callbacks
        var starts = 0
        var active = false

        override fun start(callbacks: VoiceRecognition.Callbacks, source: ParcelFileDescriptor?) {
            check(!active)
            check(source == null)
            this.callbacks = callbacks
            active = true
            starts++
            callbacks.ready("ar-LB", true)
        }

        override fun stop() { active = false }
    }

    private class Playback : VoicePlayback {
        override val localeTag = "ar-LB"
        lateinit var start: () -> Unit
        lateinit var finish: (Boolean) -> Unit
        var plays = 0

        override fun play(response: VoiceResponse, onStart: () -> Unit, onFinished: (Boolean) -> Unit) {
            plays++
            start = onStart
            finish = onFinished
        }

        override fun stop() {}
    }
}
