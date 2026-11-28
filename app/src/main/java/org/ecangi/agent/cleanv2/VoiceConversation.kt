package org.ecangi.agent.cleanv2

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.ecangi.agent.cleanv2.VoiceDiagnostics.Event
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
    private val barge: VoiceCutIn = AndroidVoiceCutIn(context, tts),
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
    private val focus = focusFactory {
        currentTurn()?.let { fail(it, "توقّف الصوت لأن تطبيق تاني عم يستخدمه. فيك ترجع تجرّب.") }
    }
    private var bargeTurn: Turn? = null
    private var recognitionTag = VoiceSettings.language(context).recognitionTag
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
        if (machine.active != null || ScreenPolicy.stopped.get()) return false
        if (!VoiceAudioLease.acquire(this)) { report(Event.SESSION_CONFLICT); return false }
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
        cancelRequest()
        recognizerLocale.value = null
        synthesisLocale.value = null
        caption.value = ""
        speech.clear()
        recoveringAt = null
        recognition.stop()
        playback.stop()
        barge.resetRoute()
        focus.release()
        barge.stop { VoiceAudioLease.release(this); machine.stopped(turn) }
    }
    private fun listen(turn: Turn) {
        if (!accepts(turn, setOf(Phase.STARTING))) return
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            report(Event.MICROPHONE)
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
                report(Event.STT, code)
                if (code == android.speech.SpeechRecognizer.ERROR_AUDIO || code == android.speech.SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS)
                    report(Event.MICROPHONE, code)
                fail(turn, VoiceSettings.problem(code) ?: "توقّف التعرّف على الكلام (رمز $code). جرّب مرّة تانية.")
            },
            released = { barge.stop() },
            ready = { tag, local ->
                if (accepts(turn, listening)) {
                    if (accepts(turn, setOf(Phase.STARTING, Phase.TRANSCRIBING))) machine.move(turn, Phase.LISTENING)
                    recognitionTag = tag
                    recognizerLocale.value = if (local) "$tag · على الهاتف" else "$tag · عبر الإنترنت"
                    recoveringAt?.let { VoiceMetrics.add(context, VoiceMetrics.Kind.RECOVERY_MS, now() - it) }
                    recoveringAt = null
                }
            }
        ))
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
        if (!machine.move(turn, Phase.BUFFERING)) { report(Event.LATE_REPLY); return }
        request = null
        VoiceMetrics.add(context, VoiceMetrics.Kind.MODEL_REPLY_MS, now() - submittedAt)
        if (response.spoken.isBlank()) {
            machine.move(turn, Phase.SPEAKING)
            machine.next(turn)?.let { listen(it) }
            return
        }
        if (!focus.acquire()) { fail(turn, "الصوت مش متاح هلّق. فيك تشوف الجواب عالشاشة."); return }
        val cutIn = recognition.supportsRecorded() && barge.prepare()
        playback.play(response, onStart = {
            if (machine.move(turn, Phase.SPEAKING)) {
                synthesisLocale.value = playback.localeTag
                VoiceMetrics.add(context, VoiceMetrics.Kind.FIRST_AUDIO_MS, now() - submittedAt)
                if (cutIn) {
                    bargeTurn = turn
                    barge.capture({ onCapture(turn, it) }, {
                        report(Event.MICROPHONE)
                        if (accepts(turn, setOf(Phase.INTERRUPTED)) || barge.finishingInterruption) lostInterruption(turn)
                    })
                }
            } else report(Event.LATE_PLAYBACK)
        }, onFinished = { failed ->
            if (!accepts(turn, setOf(Phase.BUFFERING, Phase.SPEAKING)) || barge.finishingInterruption) return@play
            barge.resetRoute()
            focus.release()
            bargeTurn = null
            if (failed) {
                report(Event.TTS)
                fail(turn, "ما قدرنا نشغّل كل الجواب بصوت متوفّر عالهاتف. الجواب مكتوب بالمحادثة.")
            }
            else {
                machine.move(turn, Phase.SPEAKING)
                val next = machine.next(turn) ?: return@play
                barge.stop { if (currentTurn() == next) listen(next) }
            }
        })
    }
    fun interruptManually() {
        val turn = currentTurn() ?: return
        if (!interrupt(turn)) return
        bargeTurn = null
        barge.resetRoute()
        val next = machine.next(turn) ?: return
        barge.stop { listen(next) }
    }
    private fun interrupt(turn: Turn): Boolean {
        if (!machine.move(turn, Phase.INTERRUPTED)) return false
        val at = now()
        playback.stop()
        VoiceMetrics.add(context, VoiceMetrics.Kind.CUT_IN_MS, now() - at)
        focus.release()
        return true
    }
    private fun onCapture(turn: Turn, event: InterruptCapture.Event) {
        if (bargeTurn != turn) {
            if (event is InterruptCapture.Event.Complete) event.pcm.fill(0)
            return
        }
        when (event) {
            InterruptCapture.Event.Started -> interrupt(turn)
            InterruptCapture.Event.TooLong -> lostInterruption(turn)
            is InterruptCapture.Event.Complete -> {
                if (!accepts(turn, setOf(Phase.INTERRUPTED))) { event.pcm.fill(0); return }
                bargeTurn = null
                barge.resetRoute()
                barge.stop {
                    if (!accepts(turn, setOf(Phase.INTERRUPTED))) { event.pcm.fill(0); return@stop }
                    recognition.transcribe(event.pcm, recognitionTag) { captured -> capturedResult(turn, captured) }
                }
            }
        }
    }
    private fun capturedResult(turn: Turn, captured: RecordedVoiceRecognition.Result) {
        if (!accepts(turn, setOf(Phase.INTERRUPTED))) return
        val text = captured.acceptedText() ?: run {
            captured.error?.let { report(Event.STT, it) }
            lostInterruption(turn, captured.error)
            return
        }
        if (BargeIn.meaning(text) == BargeIn.Companion.Meaning.STOP) { end(); return }
        val next = machine.next(turn) ?: return
        machine.move(next, Phase.ENDPOINTING)
        if (!machine.move(next, Phase.THINKING)) return
        caption.value = text
        submittedAt = now()
        onRequest?.invoke(next, text)
    }
    private fun lostInterruption(turn: Turn, code: Int? = null) {
        report(Event.PREFIX_UNPROVEN)
        fail(turn, code?.let(VoiceSettings::problem) ?: "ما تأكّدنا من أوّل كلامك. اضغط «جرّب مرّة تانية» وقل الطلب من جديد.")
    }
    private fun cancelRequest() {
        val job = request
        request = null
        if (job?.isActive != true) return
        job.invokeOnCompletion { if (it == null) report(Event.CANCELLATION) }
        job.cancel()
    }
    private fun report(event: Event, code: Int? = null) = VoiceDiagnostics.report(context, event, code)
    fun fail(turn: Turn, message: String) {
        if (!machine.move(turn, Phase.ERROR, message)) return
        endpoint?.cancel()
        cancelRequest()
        bargeTurn = null
        recognition.stop()
        barge.stop()
        playback.stop()
        barge.resetRoute()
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
