package org.ecangi.agent.cleanv2.voice

import android.content.ComponentName
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import org.ecangi.agent.cleanv2.AppLanguage

/** His voice choices on this phone: the language he dictates in, and whether unsent dictated words may be stored. */
internal object VoiceSettings {
    private const val LANGUAGE = "dictation_language"
    private const val KEEP = "keep_dictated_drafts"
    private const val OVER_SPEAKER = "interrupt_over_speaker"

    private fun store(context: Context) = context.getSharedPreferences(VoiceOutput.PREFS, Context.MODE_PRIVATE)

    /** Null: the language of Eagle's screens. */
    fun chosenLanguage(context: Context): String? =
        store(context).getString(LANGUAGE, null)?.takeIf { it in AppLanguage.ORDER }

    fun language(context: Context): String = chosenLanguage(context) ?: AppLanguage.current(context)

    fun setLanguage(context: Context, language: String?) =
        store(context).edit().putString(LANGUAGE, language).apply()

    fun keepsDrafts(context: Context): Boolean = store(context).getBoolean(KEEP, true)

    /** Grows with each change of [keepsDrafts], so the draft on the screen is written again by the new rule. */
    var draftRule by mutableIntStateOf(0)
        private set

    fun setKeepsDrafts(context: Context, keep: Boolean) {
        store(context).edit().putBoolean(KEEP, keep).apply()
        draftRule++
    }

    /** May his voice interrupt a reading from the loudspeaker too; with headphones it always may. */
    fun overSpeaker(context: Context): Boolean = store(context).getBoolean(OVER_SPEAKER, false)

    fun setOverSpeaker(context: Context, on: Boolean) = store(context).edit().putBoolean(OVER_SPEAKER, on).apply()
}

/** Which speech services are used. Null, always outside the device tests: the phone's own. */
internal object VoiceSources {
    @Volatile var recognizer: ComponentName? = null
    @Volatile var speaker: String? = null
}
