package org.ecangi.agent.cleanv2

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.ecangi.agent.cleanv2.VoiceTurnState.Phase
import org.ecangi.agent.cleanv2.VoiceTurnState.Turn
import org.ecangi.agent.iaaa.screen.EnableService
import org.ecangi.agent.iaaa.screen.ScreenPolicy

/** Owns recognition, request and playback until the owner ends the foreground session. Main thread only. */
internal class VoiceConversation(
    private val context: Context,
    private val scope: CoroutineScope,
    private val stop: StopController,
    private val tts: TtsManager,
    private val recognition: VoiceRecognition = AndroidVoiceRecognition(context),
    private val playback: VoicePlayback = AndroidVoicePlayback(tts),
    private val clock: () -> Long = SystemClock::elapsedRealtime,
    focusFactory: ((() -> Unit) -> VoiceFocus.Control) = { VoiceFocus(context).control(it) }
) {
    companion object {
        fun speakable(text: String): String = SpeechText.clean(text)
    }

    private val machine = VoiceTurnState()
    val state = machine.state
    private val caption = MutableStateFlow("")
    val transcript = caption.asStateFlow()
    private val synthesisLocale = MutableStateFlow<String?>(null)
    val voiceLocale = synthesisLocale.asStateFlow()
    private val recognizerLocale = MutableStateFlow<String?>(null)
    val recognitionLocale = recognizerLocale.asStateFlow()
    private val speech = SpeechMerge()
    private val main = Handler(Looper.getMainLooper())
    private val barge = BargeIn(::interrupt)
    private val focus = focusFactory {
        currentTurn()?.let { fail(it, "توقّف الصوت لأن تطبيق تاني عم يستخدمه. فيك ترجع تجرّب.") }
    }
    private var bargeTurn: Turn? = null
    private var endpoint: Job? = null
    private var request: Job? = null
    private var onRequest: ((Turn, String) -> Unit)? = null
    private var lastSpeechEnd: Long? = null
    private var submittedAt = 0L
    private var recoveringAt: Long? = null
    private val stoppedListener: (Boolean) -> Unit = { if (it) main.post { if (ScreenPolicy.stopped.get()) end() } }

    private fun currentTurn() = machine.active?.turn
    private fun accepts(turn: Turn, phases: Set<Phase>) =
        machine.active?.let { it.turn == turn && it.phase in phases } == true

    fun start(send: (Turn, String) -> Unit): Boolean {
        if (machine.active != null || ScreenPolicy.stopped.get() || !VoiceAudioLease.acquire(this)) return false
        val turn = machine.start() ?: return false
        onRequest = send
        stop.register("talk", ::end)
        ScreenPolicy.addStopListener(stoppedListener)
        VoiceAudioLease.whenReady(this) { listen(turn) }
        return true
    }

    fun track(turn: Turn, job: Job) {
        if (accepts(turn, setOf(Phase.THINKING))) request = job else job.cancel()
    }

    fun end() {
        val turn = machine.stop() ?: return
        stop.remove("talk")
        ScreenPolicy.removeStopListener(stoppedListener)
        EnableService.cancelPending()
        onRequest = null
        bargeTurn = null
        endpoint?.cancel()
        request?.cancel()
        request = null
        recognizerLocale.value = null
        synthesisLocale.value = null
        caption.value = ""
        speech.clear()
        recoveringAt = null
        recognition.stop()
        playback.stop()
        CallPath.end(context, tts)
        focus.release()
        barge.stop { VoiceAudioLease.release(this); machine.stopped(turn) }
    }

    private fun listen(turn: Turn, source: ParcelFileDescriptor? = null) {
        if (!accepts(turn, setOf(Phase.STARTING))) {
            source?.close()
            return
        }
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            source?.close()
            fail(turn, "اسمح بالميكروفون من إعدادات الهاتف وجرّب مرّة تانية.")
            return
        }
        speech.clear()
        caption.value = ""
        lastSpeechEnd = null
        recognition.start(VoiceRecognition.Callbacks(
            final = { text -> heard(turn, text) },
            partial = { if (accepts(turn, listening)) caption.value = it },
            speaking = { speaking(turn, it) },
            failure = { code ->
                VoiceMetrics.add(context, VoiceMetrics.Kind.RECOGNITION_ERROR)
                fail(turn, VoiceSettings.problem(code) ?: "توقّف التعرّف على الكلام (رمز $code). جرّب مرّة تانية.")
            },
            released = { barge.stop() },
            ready = { tag, local ->
                if (accepts(turn, listening)) {
                    if (accepts(turn, setOf(Phase.STARTING, Phase.TRANSCRIBING))) machine.move(turn, Phase.LISTENING)
                    recognizerLocale.value = if (local) "$tag · على الهاتف" else "$tag · عبر الإنترنت"
                    recoveringAt?.let { VoiceMetrics.add(context, VoiceMetrics.Kind.RECOVERY_MS, now() - it) }
                    recoveringAt = null
                }
            }
        ), source)
    }

    private fun heard(turn: Turn, text: String) {
        if (!accepts(turn, listening)) return
        lastSpeechEnd?.let { VoiceMetrics.add(context, VoiceMetrics.Kind.TRANSCRIPT_MS, now() - it) }
        caption.value = text
        speech.add(text, now())
        machine.move(turn, Phase.ENDPOINTING)
        armEndpoint(turn)
    }

    private fun speaking(turn: Turn, speaking: Boolean) {
        if (!accepts(turn, listening)) return
        if (speaking) lastSpeechEnd = null else if (lastSpeechEnd == null) lastSpeechEnd = now()
        speech.speaking(speaking, now())
        val phase = when {
            speaking -> Phase.USER_SPEAKING
            speech.active -> Phase.ENDPOINTING
            else -> Phase.TRANSCRIBING
        }
        machine.move(turn, phase)
        armEndpoint(turn)
    }

    private fun armEndpoint(turn: Turn) {
        endpoint?.cancel()
        val wait = speech.remaining(now()) ?: return
        endpoint = scope.launch {
            delay(wait)
            if (!accepts(turn, listening)) return@launch
            val ended = speech.stoppedSince
            val utterance = speech.take(now())
            if (utterance == null) { armEndpoint(turn); return@launch }
            if (BargeIn.meaning(utterance) == BargeIn.Companion.Meaning.STOP) { end(); return@launch }
            if (!machine.move(turn, Phase.THINKING)) return@launch
            VoiceMetrics.add(context, VoiceMetrics.Kind.ENDPOINT_MS, now() - ended)
            recognition.stop()
            submittedAt = now()
            onRequest?.invoke(turn, utterance)
        }
    }

    fun answered(turn: Turn, response: VoiceResponse) {
        if (!machine.move(turn, Phase.BUFFERING)) return
        request = null
        VoiceMetrics.add(context, VoiceMetrics.Kind.MODEL_REPLY_MS, now() - submittedAt)
        if (response.spoken.isBlank()) {
            machine.move(turn, Phase.SPEAKING)
            machine.next(turn)?.let { listen(it) }
            return
        }
        if (!focus.acquire()) { fail(turn, "الصوت مش متاح هلّق. فيك تشوف الجواب عالشاشة."); return }
        val cutIn = CallPath.begin(context, tts)
        playback.play(response, onStart = {
            if (machine.move(turn, Phase.SPEAKING)) {
                synthesisLocale.value = playback.localeTag
                VoiceMetrics.add(context, VoiceMetrics.Kind.FIRST_AUDIO_MS, now() - submittedAt)
                if (cutIn) { bargeTurn = turn; barge.start(echo = true) }
            }
        }, onFinished = { failed ->
            if (!accepts(turn, setOf(Phase.BUFFERING, Phase.SPEAKING))) return@play
            CallPath.end(context, tts)
            focus.release()
            bargeTurn = null
            if (failed) fail(turn, "ما قدرنا نشغّل كل الجواب بصوت متوفّر عالهاتف. الجواب مكتوب بالمحادثة.")
            else {
                machine.move(turn, Phase.SPEAKING)
                val next = machine.next(turn) ?: return@play
                barge.stop { if (currentTurn() == next) listen(next) }
            }
        })
    }

    private fun interrupt() {
        val turn = bargeTurn ?: return
        if (!machine.move(turn, Phase.INTERRUPTED)) return
        bargeTurn = null
        val at = now()
        playback.stop()
        VoiceMetrics.add(context, VoiceMetrics.Kind.CUT_IN_MS, now() - at)
        CallPath.end(context, tts)
        focus.release()
        val next = machine.next(turn) ?: return
        barge.stop { if (currentTurn() == next) listen(next) }
    }

    fun fail(turn: Turn, message: String) {
        if (!machine.move(turn, Phase.ERROR, message)) return
        endpoint?.cancel()
        request?.cancel()
        request = null
        bargeTurn = null
        recognition.stop()
        barge.stop()
        playback.stop()
        CallPath.end(context, tts)
        focus.release()
    }

    fun muteOrResume() {
        val active = machine.active ?: return
        val turn = active.turn
        when (active.phase) {
            Phase.MUTED, Phase.ERROR -> if (!ScreenPolicy.stopped.get()) {
                if (active.phase == Phase.ERROR) recoveringAt = now()
                machine.next(turn)?.let { next -> barge.stop { listen(next) } }
            }
            in listening -> if (machine.move(turn, Phase.MUTED)) {
                endpoint?.cancel()
                recognition.stop()
                speech.clear()
                caption.value = ""
            }
            else -> Unit
        }
    }

    private fun now() = clock()
    private val listening = setOf(Phase.STARTING, Phase.LISTENING, Phase.USER_SPEAKING, Phase.TRANSCRIBING, Phase.ENDPOINTING)
}
