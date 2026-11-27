package org.ecangi.agent.cleanv2

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Voice conversation (🗣): Eagle listens; when the owner pauses, his words are sent; the answer is read aloud;
 * then Eagle listens again — until he taps 🗣 again or presses Stop. Plain dictation (🎤) is unchanged:
 * there nothing is sent until he presses Send.
 */
class VoiceConversation(private val tts: TtsManager, private val stop: StopController) {
    var active by mutableStateOf(false)
        private set

    companion object {
        /** Pure: the answer as it should be spoken — no markdown, no source markers, not endless. */
        fun speakable(text: String): String = SpeechText.clean(text)
    }

    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    /** Talking over Eagle stops it at once; stopping the voice hands the turn back to him (listen again). */
    private val barge = BargeIn { tts.stop() }

    /** One microphone user at a time: the floating microphone steps aside for the whole talk. */
    private fun floating(paused: Boolean) { org.ecangi.agent.iaaa.screen.EagleAccessibilityService.instance?.pauseFloatingMic(paused) }

    fun start(listen: () -> Unit) { active = true; floating(true); stop.register("talk") { end() }; listen() }

    fun end() { if (!active) return; active = false; stop.remove("talk"); main.removeCallbacksAndMessages(null); barge.stop(); tts.stop(); floating(false) }

    /** He paused: send only if he stays quiet a moment (a sentence cut by a breath is not sent half-way). */
    fun heard(send: () -> Unit) { main.removeCallbacksAndMessages(null); main.postDelayed({ if (active) send() }, SpeechMerge.SETTLE_MS) }

    /** After each answer: read it aloud, then listen again (a failed voice ends the conversation). */
    fun answered(text: String, listen: () -> Unit, onFail: () -> Unit) {
        if (!active) return
        floating(true)   // dictation just ended and gave it back; keep it aside while Eagle talks
        tts.speak(speakable(text), onStart = { main.postDelayed({ if (active) barge.start(echo = true) }, 200) }) { failed ->
            barge.stop()
            when { !active -> Unit; failed -> { end(); onFail() }; else -> listen() }
        }
    }
}
