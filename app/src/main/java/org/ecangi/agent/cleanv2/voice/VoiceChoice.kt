package org.ecangi.agent.cleanv2.voice

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import java.util.Locale

/** Pure choice among the voices installed on this phone. */
internal object VoiceChoice {
    /** Voices of [lang] that work on the phone itself: a network voice would send the text he hears away. */
    fun local(voices: Collection<Voice>?, lang: String): List<String> = voices.orEmpty()
        .filter { it.locale?.language == lang && !it.isNetworkConnectionRequired }.map { it.name }.distinct().sorted()

    /** The voice after [current]; after the last one comes the phone's own choice (null). */
    fun next(names: List<String>, current: String?): String? {
        val at = names.indexOf(current)
        return if (current == null || at < 0) names.firstOrNull() else names.getOrNull(at + 1)
    }

    private fun store(context: Context) = context.getSharedPreferences(VoiceOutput.PREFS, Context.MODE_PRIVATE)

    fun saved(context: Context, lang: String): String? = store(context).getString(KEY + lang, null)

    fun save(context: Context, lang: String, name: String?) = store(context).edit().putString(KEY + lang, name).apply()

    /** Sets the language, then his voice for it; the result says whether the phone has that language at all. */
    fun use(context: Context, tts: TextToSpeech, lang: String): Int {
        val result = tts.setLanguage(Locale.forLanguageTag(lang))
        val name = saved(context, lang)
        if (name != null) tts.voices.orEmpty().firstOrNull { it.name == name && !it.isNetworkConnectionRequired }
            ?.let { tts.voice = it }
        return result
    }

    private const val KEY = "voice_"
}
