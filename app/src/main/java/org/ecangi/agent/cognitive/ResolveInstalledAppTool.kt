package org.ecangi.agent.cognitive

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.ToolDefinition
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/** Resolve launcher-visible Android applications by their human-readable labels. */
object InstalledAppResolver {
    data class App(val label: String, val packageName: String)

    private fun normalized(text: String): String = text.trim()
        .lowercase(Locale.ROOT).replace(Regex("[\\s_-]+"), " ")

    private val photosAliases = setOf("فوتو", "فوتوز", "صور", "الصور", "photo", "photos", "google photos")
    private val galleryAliases = setOf("معرض", "المعرض", "gallery")

    fun matchCandidates(apps: List<App>, query: String): List<App> {
        val target = normalized(query)
        if (target.length !in 2..100) return emptyList()
        val selected = apps.filter { app ->
            val label = normalized(app.label)
            val pkg = app.packageName.lowercase(Locale.ROOT)
            label == target || pkg == target ||
                (target in photosAliases && pkg == "com.google.android.apps.photos") ||
                (target in galleryAliases && (label.contains("gallery") || label.contains("معرض")))
        }
        if (selected.isNotEmpty()) return selected.sortedBy { it.packageName }.take(8)
        return apps.filter { app ->
            val label = normalized(app.label)
            label.contains(target) || target.contains(label) && label.length >= 4
        }.sortedWith(compareBy<App> { it.label.length }.thenBy { it.packageName }).take(8)
    }

    fun lookup(context: Context, query: String): List<App> {
        val pm = context.packageManager
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        @Suppress("DEPRECATION")
        val candidates = pm.queryIntentActivities(launcher, 0)
            .mapNotNull { info ->
                val pkg = info.activityInfo?.packageName.orEmpty()
                if (pkg.isBlank()) null else App(info.loadLabel(pm).toString(), pkg)
            }.distinctBy { it.packageName }
        return matchCandidates(candidates, query)
    }
}

/** Discovery is read-only and never opens a different app without an owner command. */
class ResolveInstalledAppTool(private val context: Context) : NativeTool {
    override val definition = ToolDefinition(
        "resolve_installed_app",
        "Find a launcher-visible Android application by its display name or Arabic/English alias. " +
            "Use before navigate_device if the owner supplied a human-readable app name. " +
            "Returns package candidates, does not launch or modify anything.",
        JSONObject("""{"type":"object","properties":{"app_name":{"type":"string"}},"required":["app_name"],"additionalProperties":false}""")
    )

    override suspend fun execute(arguments: JSONObject): String {
        require(arguments.length() == 1)
        val rows = InstalledAppResolver.lookup(context, arguments.getString("app_name"))
        return JSONObject().put("status", when (rows.size) {
            0 -> "APP_NOT_FOUND"
            1 -> "FOUND"
            else -> "APP_AMBIGUOUS"
        }).put("matches", JSONArray().also { out ->
            rows.forEach { out.put(JSONObject().put("label", it.label)
                .put("package_name", it.packageName)) }
        }).toString()
    }
}
