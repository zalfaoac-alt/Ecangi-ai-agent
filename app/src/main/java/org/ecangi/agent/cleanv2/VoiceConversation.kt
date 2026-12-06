package org.ecangi.agent.cleanv2

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Voice conversation (🗣): Eagle listens; when the owner pauses, his words are sent; the answer is read aloud;
 * then Eagle listens again — until he taps 🗣 again or presses Stop. Plain dictation (🎤) is unchanged:
 * there nothing is sent until he presses Send.
 */
class VoiceConversation(private val tts: TtsManager, private val stop: StopController, private val context: android.content.Context? = null) {
    var active by mutableStateOf(false)
        private set

    companion object {
        /** Pure: the answer as it should be spoken — no markdown, no source markers, not endless. */
        fun speakable(text: String): String = SpeechText.clean(text)
    }

    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    private val speechEcho = SpeechEchoDelay(main)
    private val approvalNotice = ApprovalVoiceNotice(
        { words, started, done -> tts.speakWithResult(words, onStart = started) { done() } }, tts::stop
    )

    internal fun observeApproval(id: String?, microphoneActive: Boolean, language: String) {
        approvalNotice.observe(id, active && !tts.outputMuted.value, language, microphoneBusy = microphoneActive)
    }
    /** Talking over Eagle stops it at once; stopping the voice hands the turn back to him (listen again). */
    private val barge = BargeIn { context?.let { CallPath.end(it, tts) }; tts.stop() }

    // The conversation keeps its own hold between capture and speech, including while approval waits.
    private val micHold = Any()
    private fun floating(paused: Boolean) {
        if (paused) FloatingMicOwnership.hold(micHold) else FloatingMicOwnership.release(micHold)
    }

    fun start(listen: () -> Unit) { active = true; floating(true); stop.register("talk") { end() }; listen() }

    fun end() { if (!active) return; active = false; approvalNotice.stopNotice(); org.ecangi.agent.iaaa.screen.EnableService.cancelPending(); stop.remove("talk"); main.removeCallbacksAndMessages(null); speechEcho.cancel(); barge.stop(); tts.stop(); context?.let { CallPath.end(it, tts) }; floating(false) }

    private var pending: Runnable? = null
    private var said = ""

    /** He paused: send only when he has finished (SpeechMerge.waitFor — longer after "و…", "and…"), never mid-sentence. */
    fun heard(text: String, send: () -> Unit) {
        said = text; pending?.let(main::removeCallbacks)
        pending = Runnable { pending = null; if (active) send() }.also { main.postDelayed(it, SpeechMerge.waitFor(text)) }
    }

    /** He is talking again: hold the request; he stopped: the wait starts again. */
    fun speaking(on: Boolean) {
        val p = pending ?: return
        main.removeCallbacks(p)
        // Talking holds the request; it is posted again when he stops — or after 15 s at most (a stuck "talking").
        main.postDelayed(p, if (on) 15_000 else SpeechMerge.waitFor(said))
    }

    /** After each answer: partial audio is reported, and only total failure ends the conversation. */
    fun answered(text: String, listen: () -> Unit, onFail: () -> Unit) {
        if (!active) return
        approvalNotice.stopNotice()
        floating(true)   // Idempotent; a dictation end does not release the conversation's hold.
        if (tts.outputMuted.value) { listen(); return }
        context?.let { CallPath.begin(it, tts) }
        tts.speakWithResult(speakable(text), onStart = {
            speechEcho.afterStart { if (active && !tts.outputMuted.value) barge.start(echo = true) }
        }) { result ->
            speechEcho.cancel(); barge.stop(); context?.let { CallPath.end(it, tts) }
            if (active) when (result) {
                SpeechPlaybackResult.FAILED -> { end(); onFail() }
                SpeechPlaybackResult.PARTIAL -> { onFail(); listen() }
                else -> listen()
            }
        }
    }
}
