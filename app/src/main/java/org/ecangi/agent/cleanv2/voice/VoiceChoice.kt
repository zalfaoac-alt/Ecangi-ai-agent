package org.ecangi.agent.cleanv2.voice

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import java.util.Locale

/** Pure choice among the voices installed on this phone. */
internal object VoiceChoice {
    /** Voices of [lang] that work on the phone itself: a network voice would send the text he hears away. */
    fun local(voices: Collection<Voice>?, lang: String): List<String> = voices.orEmpty()
        .filter { usable(it) && speaks(it, lang) }.map { it.name }.distinct().sorted()

    /** The place of [name] among [names], counted from 1; 0 is the phone's own voice. */
    fun place(names: List<String>, name: String?): Int = names.indexOf(name) + 1

    private fun usable(voice: Voice) = !voice.isNetworkConnectionRequired &&
        TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in voice.features.orEmpty()

    /** Engines write a language as two letters or three ("ar" or "ara"). */
    private fun speaks(voice: Voice, lang: String): Boolean {
        val own = voice.locale ?: return false
        return own.language == lang ||
            runCatching { own.isO3Language == Locale.forLanguageTag(lang).isO3Language }.getOrDefault(false)
    }

    private fun store(context: Context) = context.getSharedPreferences(VoiceOutput.PREFS, Context.MODE_PRIVATE)

    fun saved(context: Context, lang: String): String? = store(context).getString(KEY + lang, null)

    fun save(context: Context, lang: String, name: String?) = store(context).edit().putString(KEY + lang, name).apply()

    /** Sets the language, then his voice for it. False when the phone has no voice of its own for that language. */
    fun use(context: Context, tts: TextToSpeech, lang: String): Boolean {
        val result = tts.setLanguage(Locale.forLanguageTag(lang))
        if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) return false
        val all = runCatching { tts.voices }.getOrNull().orEmpty()
        val names = local(all, lang)
        val chosen = saved(context, lang)?.takeIf { it in names }
        val given = runCatching { tts.voice }.getOrNull()
        // The engine's own choice may be a network voice; then the first voice on the phone reads instead.
        val name = chosen ?: if (given?.isNetworkConnectionRequired == true) names.firstOrNull() else null
        name?.let { wanted -> all.firstOrNull { it.name == wanted }?.let { tts.voice = it } }
        return name != null || given?.isNetworkConnectionRequired != true
    }

    private const val KEY = "voice_"
}
