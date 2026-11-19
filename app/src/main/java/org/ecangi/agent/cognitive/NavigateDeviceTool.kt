package org.ecangi.agent.cognitive

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import org.ecangi.agent.SovereignAccessibilityService
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.ToolDefinition
import org.json.JSONObject

/** One owner-specified Android launch action, never arbitrary shell commands. */
class NavigateDeviceTool(private val context: Context) : NativeTool {
    override val definition = ToolDefinition(
        "navigate_device",
        "Open a launcher-visible Android app by its display name or package name, OR an Android " +
            "system Settings page. Requires an explicit owner request to open/navigate. " +
            "Does not change settings or permissions. Android may reject launches from background.",
        JSONObject("""{"type":"object","properties":{"kind":{"type":"string","enum":["app","settings","app_details"]},"package_name":{"type":"string"},"app_name":{"type":"string"},"page":{"type":"string","enum":["wifi","bluetooth","applications","accessibility","storage","notification"]}},"required":["kind"],"additionalProperties":false}""")
    )
    override suspend fun execute(arguments: JSONObject): String {
        require(arguments.length() in 1..4)
        val kind = arguments.getString("kind")
        val name = arguments.optString("app_name").trim()
        val suppliedPackage = arguments.optString("package_name").trim()
        val matches = if (kind == "app" && suppliedPackage.isBlank() && name.isNotBlank())
            InstalledAppResolver.lookup(context, name) else emptyList()
        if (kind == "app" && suppliedPackage.isBlank() && matches.size != 1)
            return JSONObject().put("status", if (matches.isEmpty()) "APP_NOT_FOUND" else "APP_AMBIGUOUS")
                .put("requestedName", name).put("candidateCount", matches.size).toString()
        val pkg = suppliedPackage.ifBlank { matches.firstOrNull()?.packageName.orEmpty() }
        val page = arguments.optString("page")
        val intent = when (kind) {
            "app" -> {
                require(pkg.matches(Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+")))
                context.packageManager.getLaunchIntentForPackage(pkg)
                    ?: error("APP_NOT_VISIBLE_OR_NOT_INSTALLED")
            }
            "app_details" -> {
                require(pkg.matches(Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+")))
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + pkg))
            }
            "settings" -> Intent(when (page) {
                "wifi" -> Settings.ACTION_WIFI_SETTINGS
                "bluetooth" -> Settings.ACTION_BLUETOOTH_SETTINGS
                "applications" -> Settings.ACTION_APPLICATION_SETTINGS
                "accessibility" -> Settings.ACTION_ACCESSIBILITY_SETTINGS
                "storage" -> Settings.ACTION_INTERNAL_STORAGE_SETTINGS
                "notification" -> Settings.ACTION_APP_NOTIFICATION_SETTINGS
                else -> error("UNSUPPORTED_SETTINGS_PAGE")
            }).also {
                if (page == "notification")
                    it.putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            }
            else -> error("INVALID_NAVIGATION_KIND")
        }
        // Android package-visibility filters can hide resolveActivity while a
        // direct activity launch is still permitted. Ask the platform to resolve.
        try {
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: android.content.ActivityNotFoundException) {
            error("ANDROID_CANNOT_OPEN_DESTINATION")
        }
        // Dispatch is not success evidence. A connected Accessibility service may
        // verify the active package; otherwise report unverified, never "opened".
        val active = if (kind == "app") {
            delay(350)
            withContext(Dispatchers.Main) {
                SovereignAccessibilityService.snapshotOnce(10).optString("package")
            }
        } else ""
        val verified = kind == "app" && pkg == active
        return JSONObject().put("status", if (verified) "APP_OPEN_VERIFIED"
            else "NAVIGATION_INTENT_SENT")
            .put("kind", kind).put("page", page)
            .put("package", pkg)
            .put("verified_opened", verified)
            .toString()
    }
}
