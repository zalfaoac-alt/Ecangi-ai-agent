package org.ecangi.agent.cleanv2.voice

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.ecangi.agent.cleanv2.ReadAloudState

/** Reads an answer aloud with the phone's own voice. One reading at a time; a new tap or Stop cancels at once. */
object VoiceOutput {
    internal const val PREFS = "eagle_voice"
    private const val RATE_KEY = "rate"
    const val MAX_CHUNK = 3500
    private const val LAST_MARK = "#last="

    private var engine: TextToSpeech? = null
    private var ready = false
    private val state = ReadAloudState()
    private val mutableSpeaking = MutableStateFlow<String?>(null)

    /** The id of the message being read now, or null. */
    val speaking: StateFlow<String?> = mutableSpeaking

    fun rate(context: Context): Float =
        VoiceText.clampRate(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getFloat(RATE_KEY, 1.0f))

    fun cycleRate(context: Context): Float {
        val next = VoiceText.nextRate(rate(context))
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putFloat(RATE_KEY, next).apply()
        engine?.setSpeechRate(next)
        return next
    }

    /** One tap: the next voice of [lang], heard at once. [onChosen] gets its place and how many there are. */
    fun cycleVoice(context: Context, lang: String, sample: String, onChosen: (Int, Int) -> Unit) {
        stop()
        withEngine(context) { tts ->
            val names = VoiceChoice.local(tts.voices, lang)
            val next = VoiceChoice.next(names, VoiceChoice.saved(context, lang))
            VoiceChoice.save(context, lang, next)
            onChosen(if (next == null) 0 else names.indexOf(next) + 1, names.size)
            VoiceChoice.use(context, tts, lang)
            tts.speak(sample, TextToSpeech.QUEUE_FLUSH, null, "sample")
        }
    }

    /** Main thread. [onProblem] gets a message key when no voice exists for the language. */
    fun read(
        context: Context, messageId: String, markdown: String, appLang: String,
        onProblem: (VoiceText.Key) -> Unit
    ) {
        stop()
        val spoken = VoiceText.forSpeech(markdown)
        if (spoken.isBlank()) return
        val tag = VoiceText.speechTag(spoken, appLang)
        val id = state.begin()
        mutableSpeaking.value = messageId
        withEngine(context) { tts ->
            val result = VoiceChoice.use(context, tts, tag)
            if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) {
                finish(id); onProblem(VoiceText.Key.NO_VOICE)
            } else {
                tts.setSpeechRate(rate(context))
                val parts = chunks(spoken)
                parts.forEachIndexed { index, part ->
                    val mode = if (index == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
                    tts.speak(part, mode, null, id + LAST_MARK + (index == parts.lastIndex))
                }
            }
        }
    }

    fun stop() {
        engine?.stop()
        state.stop()
        mutableSpeaking.value = null
    }

    private fun finish(id: String) { if (state.finish(id)) mutableSpeaking.value = null }

    private fun withEngine(context: Context, use: (TextToSpeech) -> Unit) {
        if (ready) { engine?.let(use); return }
        engine = TextToSpeech(context.applicationContext) { status ->
            ready = status == TextToSpeech.SUCCESS
            if (ready) engine?.let { tts ->
                tts.setOnUtteranceProgressListener(listener())
                use(tts)
            } else mutableSpeaking.value = null
        }
    }

    private fun listener() = object : UtteranceProgressListener() {
        override fun onStart(utteranceId: String?) = Unit
        override fun onDone(utteranceId: String?) { lastOf(utteranceId)?.let { finish(it) } }
        @Deprecated("Deprecated in Java")
        override fun onError(utteranceId: String?) { lastOf(utteranceId)?.let { finish(it) } }
    }

    /** The reading id, but only when this was its last piece. */
    private fun lastOf(utteranceId: String?): String? =
        utteranceId?.takeIf { it.endsWith(LAST_MARK + true) }?.substringBefore(LAST_MARK)

    /** Splits long text at paragraph, then sentence, then space, so the engine's length limit is never hit. */
    fun chunks(text: String, max: Int = MAX_CHUNK): List<String> {
        val out = mutableListOf<String>()
        var rest = text.trim()
        while (rest.length > max) {
            val window = rest.take(max)
            // The sentence mark stays with its sentence: cut after it, not before it.
            val breaks = listOf("\n\n" to 0, ". " to 1, "؟ " to 1, " " to 0).map { (mark, keep) ->
                window.lastIndexOf(mark).let { if (it < 0) it else it + keep }
            }
            val cut = breaks.firstOrNull { it > max / 2 } ?: max
            out += rest.take(cut).trim()
            rest = rest.drop(cut).trim()
        }
        if (rest.isNotEmpty()) out += rest
        return out
    }
}
