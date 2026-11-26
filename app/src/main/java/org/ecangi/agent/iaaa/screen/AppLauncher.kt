package org.ecangi.agent.iaaa.screen

import android.content.Context
import android.content.Intent

/** Finds a launchable app by its visible name (exact, then starts-with, then contains). */
object AppLauncher {
    fun best(apps: List<Pair<String, String>>, wanted: String): Pair<String, String>? {
        val w = wanted.trim().lowercase()
        if (w.isEmpty()) return null
        return apps.firstOrNull { it.first.lowercase() == w }
            ?: apps.firstOrNull { it.first.lowercase().startsWith(w) }
            ?: apps.firstOrNull { it.first.lowercase().contains(w) }
    }

    fun find(context: Context, wanted: String): Pair<String, String>? {
        val pm = context.packageManager
        val apps = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .map { it.loadLabel(pm).toString() to it.activityInfo.packageName }
        return best(apps, wanted)
    }
}
