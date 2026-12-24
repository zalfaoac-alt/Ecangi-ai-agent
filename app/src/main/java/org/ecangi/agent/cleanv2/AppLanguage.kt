package org.ecangi.agent.cleanv2

import android.app.LocaleManager
import android.content.Context
import android.os.Build
import android.os.LocaleList

/**
 * Owner's choice (Dec 10 2026): Eagle's screens speak his language (Arabic by default for him), whatever the phone's
 * own language is. Android 13+ keeps the choice per app; it also appears in the phone's app-language settings.
 */
object AppLanguage {
    val ORDER = listOf("ar", "en", "fr")

    /** Pure: the language after [current] when the owner taps the menu entry. */
    fun next(current: String): String = ORDER[(ORDER.indexOf(current).coerceAtLeast(-1) + 1) % ORDER.size]

    /** Pure: the name shown in the menu, in that language itself. */
    fun label(tag: String): String = when (tag) { "ar" -> "العربية"; "fr" -> "Français"; else -> "English" }

    fun current(context: Context): String {
        val tags = if (Build.VERSION.SDK_INT >= 33)
            context.getSystemService(LocaleManager::class.java)?.applicationLocales?.toLanguageTags().orEmpty() else ""
        val tag = tags.substringBefore(',').substringBefore('-').ifBlank { context.resources.configuration.locales[0].language }
        return tag.takeIf { it in ORDER } ?: "en"
    }

    /** A context whose strings follow the owner's chosen language, even outside an Activity. */
    fun localized(context: Context): Context {
        val config = android.content.res.Configuration(context.resources.configuration)
        config.setLocale(java.util.Locale.forLanguageTag(current(context)))
        return context.createConfigurationContext(config)
    }

    /** Returns false where the phone cannot keep a per-app language (Android 12 and older). */
    fun set(context: Context, tag: String): Boolean {
        if (Build.VERSION.SDK_INT < 33) return false
        context.getSystemService(LocaleManager::class.java)?.applicationLocales = LocaleList.forLanguageTags(tag)
        return true
    }
}
