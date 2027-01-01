package org.ecangi.agent.iaaa.screen

import android.content.Context
import android.content.Intent

/** Finds a launchable app by its visible name (exact, then starts-with, then contains). */
object AppLauncher {
    /** The owner may say an app's name in Arabic or French while the phone labels it in English. */
    private val ALIASES = listOf(
        listOf("الحاسبة", "آلة حاسبة", "الة حاسبة", "calculatrice") to "calculator",
        listOf("الساعة", "ساعة", "horloge", "المنبه", "المنبّه") to "clock",
        listOf("الصور", "معرض الصور", "الاستوديو", "الألبوم", "galerie") to "photos",
        listOf("الإعدادات", "الاعدادات", "إعدادات", "paramètres", "parametres", "réglages") to "settings",
        listOf("الكاميرا", "كاميرا", "caméra", "camera") to "camera",
        listOf("التقويم", "الروزنامة", "تقويم", "agenda", "calendrier") to "calendar",
        listOf("الخرائط", "خرائط", "الخريطة", "cartes") to "maps",
        listOf("الرسائل", "رسائل") to "messages",
        listOf("الهاتف", "الاتصال", "téléphone") to "phone",
        listOf("المتصفح", "كروم") to "chrome",
        listOf("الملفات", "fichiers") to "files",
        listOf("الملاحظات", "مفكرة", "notes") to "notes",
        listOf("واتساب", "واتس اب", "واتس") to "whatsapp"
    )

    internal fun candidates(wanted: String): List<String> {
        val w = wanted.trim().lowercase().removePrefix("تطبيق ").removePrefix("application ")
            .removePrefix("app ").trim()
        if (w.isEmpty()) return emptyList()
        val alias = ALIASES.firstOrNull { (names, _) ->
            names.any { it.lowercase() == w || w.contains(it.lowercase()) }
        }
        return listOfNotNull(w, alias?.second)
    }

    fun best(apps: List<Pair<String, String>>, wanted: String): Pair<String, String>? =
        candidates(wanted).firstNotNullOfOrNull { w -> match(apps, w) }

    private fun match(apps: List<Pair<String, String>>, w: String): Pair<String, String>? =
        apps.firstOrNull { it.first.lowercase() == w }
            ?: apps.firstOrNull { it.first.lowercase().startsWith(w) }
            ?: apps.firstOrNull { it.first.lowercase().contains(w) }

    fun find(context: Context, wanted: String): Pair<String, String>? {
        val pm = context.packageManager
        val apps = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .map { it.loadLabel(pm).toString() to it.activityInfo.packageName }
        return best(apps, wanted)
    }
}
