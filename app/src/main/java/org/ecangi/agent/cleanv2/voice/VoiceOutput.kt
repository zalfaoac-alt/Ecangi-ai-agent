package org.ecangi.agent.cleanv2.voice

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.ecangi.agent.cleanv2.AppLanguage
import org.ecangi.agent.cleanv2.ReadAloudState
import org.ecangi.agent.cleanv2.UiWords
import org.ecangi.agent.iaaa.screen.ScreenPolicy

/**
 * Reads an answer aloud with the phone's own voice. One reading at a time; a new tap, the microphone, a call, unplugged
 * headphones or any Stop ends it at once. The written answer always stays on the screen (VOI-20). Main thread only.
 */
object VoiceOutput {
    internal const val PREFS = "eagle_voice"
    private const val RATE_KEY = "rate"
    const val MAX_CHUNK = 3500

    private val state = ReadAloudState()
    private val mutableSpeaking = MutableStateFlow<String?>(null)
    private val mutableNow = MutableStateFlow<ReadingNow?>(null)
    private var reading: Reading? = null
    private var release: () -> Unit = {}

    private val events = object : SpeechEvents {
        override fun started(utterance: String) { reading?.started(utterance) }
        override fun range(utterance: String, start: Int, end: Int) { reading?.range(utterance, start, end) }
        override fun ended(utterance: String, spoken: Boolean) { reading?.ended(utterance, spoken) }
    }
    internal val engine = SpeakingEngine(events)

    /** The id of the message being read now, or null. */
    val speaking: StateFlow<String?> = mutableSpeaking

    /** The sentence and word being heard now, or null. */
    internal val now: StateFlow<ReadingNow?> = mutableNow

    fun rate(context: Context): Float =
        VoiceText.clampRate(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getFloat(RATE_KEY, 1.0f))

    fun cycleRate(context: Context): Float = VoiceText.nextRate(rate(context)).also { setRate(context, it) }

    /** The new speed is heard at once, also in the middle of an answer. */
    fun setRate(context: Context, value: Float) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putFloat(RATE_KEY, VoiceText.clampRate(value)).apply()
        engine.rate(rate(context))
        reading?.again()
    }

    /** Main thread. [onProblem] gets a message key when the phone cannot read it; the text stays where it is. */
    fun read(
        context: Context, messageId: String, markdown: String, appLang: String,
        onProblem: (VoiceText.Key) -> Unit
    ) {
        stop()
        val spoken = VoiceText.forSpeech(markdown)
        if (spoken.isBlank()) return
        val id = state.begin()
        show(ReadingNow(messageId, false))
        SpeechLanguages.ofText(context, spoken, appLang) { tag ->
            if (state.activeId == id) begin(context, Wish(id, messageId, spoken, tag), onProblem)
        }
    }

    private class Wish(val id: String, val messageId: String, val text: String, val language: String,
        val exact: Boolean = false)

    private fun begin(context: Context, wish: Wish, onProblem: (VoiceText.Key) -> Unit) {
        engine.with(context) { tts ->
            val problem = when {
                state.activeId != wish.id -> return@with  // stopped before the engine was ready: never spoken
                tts == null -> VoiceText.Key.NO_SPEAKER
                !VoiceChoice.use(context, tts, wish.language, wish.exact) -> VoiceText.Key.NO_VOICE
                !hold(context) -> VoiceText.Key.IN_CALL
                else -> null
            }
            if (problem != null) { stop(); onProblem(problem); return@with }
            if (VoiceSound.muted(context)) onProblem(VoiceText.Key.VOLUME_OFF)
            engine.rate(rate(context))
            val fresh = Reading(wish.id, wish.messageId, Reading.sentences(wish.text), engine, ::show) {
                engine.close()  // an engine that broke is opened again at the next tap
                onProblem(VoiceText.Key.READ_FAILED)
            }
            reading = fresh
            fresh.start()
        }
    }

    /** A short sentence in his chosen voice and speed, so a choice is made by ear. */
    internal fun sample(context: Context, lang: String) {
        val screen = AppLanguage.current(context)
        val words = UiWords.translate("مرحباً، هكذا سأقرأ لك.", lang)
        stop()
        val id = state.begin()
        show(ReadingNow("sample", false))
        begin(context, Wish(id, "sample", words, lang, exact = true)) { VoiceControls.fail(it, screen) }
    }

    fun stop() {
        state.stop()
        reading = null
        engine.silence()
        show(null)
    }

    private fun show(now: ReadingNow?) {
        mutableNow.value = now
        mutableSpeaking.value = now?.messageId
        if (now == null) { reading = null; state.stop(); release(); release = {} }
    }

    /** Pauses other sound for the reading; a call, unplugged headphones or Eagle's Stop ends it. */
    private fun hold(context: Context): Boolean {
        val app = context.applicationContext
        val giveBack = VoiceSound.take(app, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT) {
            if (!VoiceInput.besideReading || VoiceSound.inCall(app)) stop()
        } ?: return false
        val unplugged = object : BroadcastReceiver() {
            override fun onReceive(receiver: Context?, intent: Intent?) = stop()
        }
        ContextCompat.registerReceiver(app, unplugged, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
            ContextCompat.RECEIVER_NOT_EXPORTED)
        val main = Handler(Looper.getMainLooper())
        val stopped: (Boolean) -> Unit = { stop -> if (stop) main.post { stop() } }
        ScreenPolicy.addStopListener(stopped)
        release = {
            giveBack()
            runCatching { app.unregisterReceiver(unplugged) }
            ScreenPolicy.removeStopListener(stopped)
        }
        return true
    }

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
