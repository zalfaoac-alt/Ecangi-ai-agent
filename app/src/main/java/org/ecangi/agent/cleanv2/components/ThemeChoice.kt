package org.ecangi.agent.cleanv2.components

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.ecangi.agent.cleanv2.tr

/** The look of every Eagle screen: like the phone (the start value), always light or always dark. */
internal object ThemeChoice {
    enum class Mode { PHONE, LIGHT, DARK }
    private const val PREFS = "eagle_theme"
    private const val KEY = "mode"

    /** The choice in use now; changing it redraws every screen. */
    var mode by mutableStateOf(Mode.PHONE)
        private set

    fun next(current: Mode): Mode = Mode.entries[(current.ordinal + 1) % Mode.entries.size]

    /** Only a known choice is accepted from storage. */
    fun valid(stored: String?): Mode = Mode.entries.firstOrNull { it.name == stored } ?: Mode.PHONE

    fun dark(choice: Mode, phoneIsDark: Boolean): Boolean = choice == Mode.DARK || choice == Mode.PHONE && phoneIsDark

    fun title(choice: Mode): String = tr("المظهر: %s", when (choice) {
        Mode.PHONE -> tr("مثل الهاتف")
        Mode.LIGHT -> tr("فاتح")
        Mode.DARK -> tr("داكن")
    })

    private fun store(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun load(context: Context) { mode = valid(store(context).getString(KEY, null)) }

    fun set(context: Context, choice: Mode) {
        mode = choice
        store(context).edit().putString(KEY, choice.name).apply()
    }
}
