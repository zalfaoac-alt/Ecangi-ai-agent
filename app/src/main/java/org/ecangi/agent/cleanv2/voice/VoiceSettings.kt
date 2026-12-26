package org.ecangi.agent.cleanv2.voice

import android.content.ComponentName
import android.content.Context
import org.ecangi.agent.cleanv2.AppLanguage

/** His voice choices on this phone: the language he dictates in, and whether unsent dictated words may be stored. */
internal object VoiceSettings {
    private const val LANGUAGE = "dictation_language"
    private const val KEEP = "keep_dictated_drafts"

    private fun store(context: Context) = context.getSharedPreferences(VoiceOutput.PREFS, Context.MODE_PRIVATE)

    /** Null: the language of Eagle's screens. */
    fun chosenLanguage(context: Context): String? =
        store(context).getString(LANGUAGE, null)?.takeIf { it in AppLanguage.ORDER }

    fun language(context: Context): String = chosenLanguage(context) ?: AppLanguage.current(context)

    fun setLanguage(context: Context, language: String?) =
        store(context).edit().putString(LANGUAGE, language).apply()

    fun keepsDrafts(context: Context): Boolean = store(context).getBoolean(KEEP, true)

    fun setKeepsDrafts(context: Context, keep: Boolean) = store(context).edit().putBoolean(KEEP, keep).apply()
}

/**
 * Pure: unsent words that came from the microphone (VOI-15). Typed words are kept as a draft; dictated ones are kept
 * only if he allows it. No sound is ever kept: Eagle receives words from the phone's recognizer, never audio.
 */
internal class DictatedWords {
    private var typed: String? = null
    private val spoken = mutableListOf<String>()
    private var sentence = ""

    /** [before] is the message box when he tapped the microphone. */
    @Synchronized fun begin(before: String) { if (typed == null || before.isBlank()) { forget(); typed = before } }

    /** The sentence as heard so far; each new version replaces the one before it until it is [final]. */
    @Synchronized fun heard(words: String, final: Boolean) {
        sentence = words.trim()
        if (final) settle()
    }

    /** The sentence is over, also when its recognizer failed. */
    @Synchronized fun settle() {
        if (sentence.isNotEmpty()) { spoken += sentence }
        sentence = ""
    }

    @Synchronized fun forget() { typed = null; spoken.clear(); sentence = "" }

    /** What may be written to the phone's storage for a box that now holds [box]. */
    @Synchronized fun forStorage(box: String, allowed: Boolean): String {
        if (box.isBlank()) { forget(); return box }
        val dictated = (spoken + sentence).any { it.isNotEmpty() && it in box }
        return if (dictated && !allowed) typed.orEmpty() else box
    }

    companion object { val current = DictatedWords() }
}

/** Which speech services are used. Null, always outside the device tests: the phone's own. */
internal object VoiceSources {
    @Volatile var recognizer: ComponentName? = null
    @Volatile var speaker: String? = null
}
