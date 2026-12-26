package org.ecangi.agent.cleanv2.voice

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import java.util.Locale

/** What matters about one voice of the engine. */
internal data class PhoneVoice(val name: String, val locale: Locale?, val network: Boolean, val installed: Boolean) {
    /** On the phone, installed and of this language. */
    fun safeFor(lang: String): Boolean = !network && installed && speaks(lang)

    /** Engines write a language as two letters or three ("ar" or "ara"). */
    private fun speaks(lang: String): Boolean = locale?.let { own ->
        own.language == lang ||
            runCatching { own.isO3Language == Locale.forLanguageTag(lang).isO3Language }.getOrDefault(false)
    } ?: false
}

/** The engine's own voice settings, as much of them as a choice needs. */
internal interface VoiceSwitch {
    /** False when the engine does not have this language. */
    fun language(tag: String): Boolean
    fun voices(): List<PhoneVoice>
    /** False when the engine refused it. */
    fun set(name: String): Boolean
    /** The voice that would really speak now. */
    fun active(): PhoneVoice?
}

/** Choice among the voices installed on this phone. Nothing is read by a voice that was not checked first. */
internal object VoiceChoice {
    /** Voices of [lang] that work on the phone itself: a network voice would send the text he hears away. */
    fun local(voices: Collection<Voice>?, lang: String): List<String> = names(voices.orEmpty().map(::facts), lang)

    private fun names(voices: List<PhoneVoice>, lang: String): List<String> =
        voices.filter { it.safeFor(lang) }.map { it.name }.distinct().sorted()

    /** The place of [name] among [names], counted from 1; 0 is the phone's own voice. */
    fun place(names: List<String>, name: String?): Int = names.indexOf(name) + 1

    private fun facts(voice: Voice) = PhoneVoice(voice.name, voice.locale, voice.isNetworkConnectionRequired,
        TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in voice.features.orEmpty())

    private fun store(context: Context) = context.getSharedPreferences(VoiceOutput.PREFS, Context.MODE_PRIVATE)

    fun saved(context: Context, lang: String): String? = store(context).getString(KEY + lang, null)

    fun save(context: Context, lang: String, name: String?) = store(context).edit().putString(KEY + lang, name).apply()

    /** False: this language must not be read now, because no checked voice on the phone took it. */
    fun use(context: Context, tts: TextToSpeech, lang: String, exact: Boolean = false): Boolean =
        settle(Engine(tts), lang, saved(context, lang), exact)

    /**
     * His voice, else the engine's own, else another one on the phone. An engine may refuse a voice and stay on the one
     * before it, so the voice that is really active is read back each time. With [exact], when he chooses by ear, no
     * other voice stands in for the one he touched.
     */
    fun settle(engine: VoiceSwitch, lang: String, saved: String?, exact: Boolean): Boolean {
        val names = if (engine.language(lang)) names(engine.voices(), lang) else return false
        val his = saved?.takeIf { it in names }
        return when {
            his != null && takes(engine, lang, his) -> true
            exact && saved != null -> false
            engine.active()?.safeFor(lang) == true -> true
            else -> names.any { it != his && takes(engine, lang, it) }
        }
    }

    private fun takes(engine: VoiceSwitch, lang: String, name: String): Boolean =
        engine.set(name) && engine.active()?.let { it.name == name && it.safeFor(lang) } == true

    private class Engine(private val tts: TextToSpeech) : VoiceSwitch {
        private val all = lazy { runCatching { tts.voices }.getOrNull().orEmpty() }
        override fun language(tag: String): Boolean =
            runCatching { tts.setLanguage(Locale.forLanguageTag(tag)) }.getOrDefault(TextToSpeech.ERROR) >= 0
        override fun voices() = all.value.map(::facts)
        override fun set(name: String): Boolean = all.value.firstOrNull { it.name == name }
            ?.let { wanted -> runCatching { tts.setVoice(wanted) }.getOrNull() == TextToSpeech.SUCCESS } ?: false
        override fun active() = runCatching { tts.voice }.getOrNull()?.let(::facts)
    }

    private const val KEY = "voice_"
}
