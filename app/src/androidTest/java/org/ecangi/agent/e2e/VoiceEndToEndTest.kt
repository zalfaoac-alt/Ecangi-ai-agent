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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.cancel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import org.ecangi.agent.cleanv2.CapturedAudioPipe
import org.ecangi.agent.cleanv2.CleanChatActivity
import org.ecangi.agent.cleanv2.InterruptCapture
import org.ecangi.agent.cleanv2.RecordedVoiceRecognition
import org.ecangi.agent.cleanv2.VoiceCutIn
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

    private fun liveActivityResumed(): Boolean {
        var resumed = false
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            resumed = androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry.getInstance()
                .getActivitiesInStage(androidx.test.runner.lifecycle.Stage.RESUMED)
                .any { it is org.ecangi.agent.voice.live.MainActivity }
        }
        return resumed
    }
    @Test fun ownerStopBarIsAboveComposerAndUsesTheExistingGlobalStop() {
        val policy = org.ecangi.agent.iaaa.screen.ScreenPolicy
        val previous = policy.stopped.get()
        try {
            compose.runOnIdle { policy.resume(byOwner = true) }
            val stop = compose.onNodeWithText("إيقاف Eagle").assertIsDisplayed()
            val field = compose.onNode(hasSetTextAction()).assertIsDisplayed()
            assertTrue(stop.fetchSemanticsNode().boundsInRoot.bottom <= field.fetchSemanticsNode().boundsInRoot.top)
            stop.performClick()
            compose.runOnIdle { assertTrue(policy.stopped.get()) }
            compose.onNodeWithText("تفعيل Eagle").assertIsDisplayed().performClick()
            compose.runOnIdle { assertFalse(policy.stopped.get()) }
        } finally {
            compose.runOnIdle { if (previous) policy.stopAll(byOwner = true) else policy.resume(byOwner = true) }
        }
    }

    @Test fun pendingLiveApprovalCanBeReviewedFromChatWithoutApprovingOrRestarting() {
        val queue = org.ecangi.agent.voice.live.LiveVoiceService.approvals
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val outcome = java.util.concurrent.atomic.AtomicReference<Boolean?>(null)
        try {
            queue.cancel()
            scope.launch { outcome.set(queue.request("Fixture approval", "Exact target", "Approve fixture")) }
            compose.waitUntil(10000) { queue.pending.value != null }
            val id = requireNotNull(queue.pending.value).id
            compose.onNodeWithText("عرض طلب الموافقة").assertIsDisplayed().performClick()
            compose.waitUntil(10000) { liveActivityResumed() }
            assertEquals(id, queue.pending.value?.id)
            assertNull(outcome.get())
            assertTrue(queue.decide(id, false))
            compose.waitUntil(10000) { outcome.get() == false && queue.pending.value == null }
        } finally {
            queue.cancel(); scope.cancel()
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry.getInstance()
                    .getActivitiesInStage(androidx.test.runner.lifecycle.Stage.RESUMED)
                    .filterIsInstance<org.ecangi.agent.voice.live.MainActivity>().forEach { it.finish() }
            }
        }
    }

    @Test fun emptyComposerOffersOnlyTheGeminiLiveConversationEntry() {
        compose.onNodeWithContentDescription("Start voice conversation").assertDoesNotExist()
        compose.onNodeWithContentDescription("Gemini Live").assertIsDisplayed().performClick()
        compose.waitUntil(10000) { liveActivityResumed() }
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry.getInstance()
                .getActivitiesInStage(androidx.test.runner.lifecycle.Stage.RESUMED)
                .filterIsInstance<org.ecangi.agent.voice.live.MainActivity>().forEach { it.finish() }
        }
        compose.onNodeWithContentDescription("Gemini Live").assertIsDisplayed()
    }

    @Test fun textDraftKeepsSendAndSurvivesSwitchingToLiveAndBack() {
        compose.onNode(hasSetTextAction()).performTextInput("Voice draft")
        compose.onNodeWithContentDescription("Send").assertIsDisplayed()
        compose.onNodeWithContentDescription("More actions").performClick()
        compose.onNodeWithText("Gemini Live").performClick()
        compose.waitUntil(10000) { liveActivityResumed() }
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry.getInstance()
                .getActivitiesInStage(androidx.test.runner.lifecycle.Stage.RESUMED)
                .filterIsInstance<org.ecangi.agent.voice.live.MainActivity>().forEach { it.finish() }
        }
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

    @Test fun twoShortInterruptionsUseRecordedInputAndNeverReopenALiveRecognizer() = withVoice { harness ->
        harness.start()
        harness.utterance("مرحبا إيجل")
        repeat(2) { round ->
            harness.voice.answered(harness.sent.last().first, answer())
            harness.playback.start()
            harness.capture.begin()
            assertEquals(Phase.INTERRUPTED, harness.phase)
            val clip = byteArrayOf(1, 2, 3, 4)
            harness.capture.finish(clip)
            assertArrayEquals(clip, harness.recognition.recorded)
            assertEquals("ar", harness.recognition.recordedLanguage)
            assertEquals(1, harness.recognition.starts)
            harness.recognition.finishRecorded(RecordedVoiceRecognition.Result("صحّح القياس $round", true))
            assertEquals(Phase.THINKING, harness.phase)
        }
        assertEquals(listOf("مرحبا إيجل", "صحّح القياس 0", "صحّح القياس 1"), harness.sent.map { it.second })
    }

    @Test fun unconsumedCaptureAndCanceledCallbackCannotSubmitARequest() = withVoice { harness ->
        harness.start()
        harness.utterance("مرحبا إيجل")
        harness.voice.answered(harness.sent.last().first, answer())
        harness.playback.start()
        harness.capture.begin()
        harness.capture.finish(byteArrayOf(1, 2))
        harness.recognition.finishRecorded(RecordedVoiceRecognition.Result("امسح الملف", false))
        assertEquals(Phase.ERROR, harness.phase)
        assertEquals(1, harness.recognition.starts)
        harness.voice.end()
        harness.recognition.finishRecorded(RecordedVoiceRecognition.Result("امسح الملف", true))
        assertEquals(1, harness.sent.size)
        assertEquals(VoiceTurnState.State.Idle, harness.voice.state.value)
    }

    @Test fun liveMicrophoneAndCaptureNeverCoexist() = withVoice { harness ->
        harness.start()
        val another = org.ecangi.agent.cleanv2.VoiceAudioLease.acquire(Any())
        assertFalse(another)
        harness.utterance("يا إيجل احكي")
        harness.voice.answered(harness.sent.last().first, answer())
        harness.playback.start()
        assertFalse(harness.recognition.active)
        assertTrue(harness.capture.armed)
        harness.capture.begin()
        harness.capture.finish(byteArrayOf(1, 2))
        harness.recognition.finishRecorded(RecordedVoiceRecognition.Result("وقّف", true))
        assertEquals(VoiceTurnState.State.Idle, harness.voice.state.value)
        assertFalse(harness.capture.armed)
        assertFalse(harness.recognition.active)
    }

    @Test fun androidPipeProvesARealReaderAndPreservesTheFirstFrame() {
        val pcm = byteArrayOf(0x11, 0x23, 0x45, 0x67)
        val pipe = CapturedAudioPipe.open()
        pipe.use {
            pipe.write(pcm)
            assertFalse(pipe.drained())
            val reader = ParcelFileDescriptor.dup(pipe.read.fileDescriptor)
            val observed = ParcelFileDescriptor.AutoCloseInputStream(reader).use { it.readBytes() }
            assertArrayEquals(pcm, observed)
            assertTrue(pipe.drained())
        }
    }

    @Test fun installedAndroidRecognizerDoesNotTurnSyntheticSilenceIntoAnInstruction() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext.applicationContext
        val previous = VoiceSettings.recognition(context)
        var engine: RecordedVoiceRecognition? = null
        try {
            instrumentation.runOnMainSync {
                VoiceSettings.setRecognition(context, VoiceSettings.Recognition.LOCAL)
                engine = RecordedVoiceRecognition(context)
            }
            for (language in listOf("ar-LB", "ar", "en-US")) {
                val complete = java.util.concurrent.CountDownLatch(1)
                val result = java.util.concurrent.atomic.AtomicReference<RecordedVoiceRecognition.Result>()
                instrumentation.runOnMainSync {
                    checkNotNull(engine).transcribe(ByteArray(32_000), language) {
                        result.set(it)
                        complete.countDown()
                    }
                }
                assertTrue("No result for the $language recognition probe", complete.await(20, java.util.concurrent.TimeUnit.SECONDS))
                val outcome = checkNotNull(result.get())
                android.util.Log.i("VoiceCutInProbe", "language=$language consumed=${outcome.inputConsumed} error=${outcome.error}")
                assertNull(outcome.acceptedText())
            }
        } finally {
            instrumentation.runOnMainSync {
                if (VoiceSettings.recognition(context) != previous) VoiceSettings.setRecognition(context, previous)
                engine?.stop()
            }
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
            val capture = Capture()
            var loseFocus: () -> Unit = {}
            val voice = VoiceConversation(context, CoroutineScope(root + StandardTestDispatcher(time)), StopController(),
                tts, recognition, playback, { time.currentTime }, barge = capture, focusFactory = { onLoss ->
                    loseFocus = onLoss
                    object : VoiceFocus.Control {
                        override fun acquire() = true
                        override fun release() {}
                    }
                })
            try {
                block(Harness(voice, recognition, playback, capture, time) { loseFocus() })
            } finally {
                voice.end()
                root.cancel()
                tts.shutdown()
                VoiceSettings.setCutIn(context, cutIn)
            }
    }

    private fun answer() = VoiceResponse.prepare("القيمة 12 سم.", VoiceSettings.Language.LEBANESE, false)

    private class Harness(val voice: VoiceConversation, val recognition: Recognition, val playback: Playback,
                          val capture: Capture, val time: TestCoroutineScheduler, val loseFocus: () -> Unit) {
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
        lateinit var recorded: ByteArray
        lateinit var recordedLanguage: String
        lateinit var finishRecorded: (RecordedVoiceRecognition.Result) -> Unit

        override fun supportsRecorded() = true

        override fun transcribe(pcm: ByteArray, languageTag: String, complete: (RecordedVoiceRecognition.Result) -> Unit) {
            check(!active)
            recorded = pcm.copyOf()
            recordedLanguage = languageTag
            finishRecorded = complete
        }

        override fun start(callbacks: VoiceRecognition.Callbacks, source: ParcelFileDescriptor?) {
            check(!active)
            check(source == null)
            this.callbacks = callbacks
            active = true
            starts++
            callbacks.ready("ar", true)
        }

        override fun stop() { active = false }
    }

    private class Capture : VoiceCutIn {
        override var finishingInterruption = false
        private lateinit var event: (InterruptCapture.Event) -> Unit
        var armed = false
        override fun prepare() = true
        override fun resetRoute() {}
        override fun capture(onEvent: (InterruptCapture.Event) -> Unit, onMicError: () -> Unit) {
            event = onEvent
            armed = true
        }

        fun begin() {
            check(armed)
            finishingInterruption = true
            event(InterruptCapture.Event.Started)
        }

        fun finish(pcm: ByteArray) = event(InterruptCapture.Event.Complete(pcm))

        override fun stop(onReleased: (() -> Unit)?) {
            finishingInterruption = false
            armed = false
            onReleased?.invoke()
        }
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
