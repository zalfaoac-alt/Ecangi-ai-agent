package org.ecangi.agent.cleanv2

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.ecangi.agent.iaaa.cite.MarkdownLite

/**
 * Voice conversation (🗣): Eagle listens; when the owner pauses, his words are sent; the answer is read aloud;
 * then Eagle listens again — until he taps 🗣 again or presses Stop. Plain dictation (🎤) is unchanged:
 * there nothing is sent until he presses Send.
 */
class VoiceConversation(private val tts: TtsManager, private val stop: StopController) {
    var active by mutableStateOf(false)
        private set

    companion object {
        private val MARKERS = Regex("\\[(?:S?\\d+(?:[,،]\\s*S?\\d+)*)]")
        /** Pure: the answer as it should be spoken — no markdown, no source markers, not endless. */
        fun speakable(text: String): String = MarkdownLite.plain(text).replace(MARKERS, "").replace(Regex("[ \\t]{2,}"), " ").trim().take(3500)
    }

    fun start(listen: () -> Unit) { active = true; stop.register("talk") { end() }; listen() }

    fun end() { if (!active) return; active = false; stop.remove("talk"); tts.stop() }

    /** After each answer: read it aloud, then listen again (a failed voice ends the conversation). */
    fun answered(text: String, listen: () -> Unit, onFail: () -> Unit) {
        if (!active) return
        tts.speak(speakable(text)) { failed ->
            when { !active -> Unit; failed -> { end(); onFail() }; else -> listen() }
        }
    }
}
