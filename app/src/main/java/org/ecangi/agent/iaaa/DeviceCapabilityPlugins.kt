package org.ecangi.agent.iaaa

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.provider.MediaStore
import org.json.JSONObject

/**
 * Bundled Android capability probes. They do not send mail, alter settings,
 * or read photo contents. Every probe requires explicit per-call approval.
 */
class PhotoAccessPlugin(private val context: Context) : BasePlugin {
    override val id = "device_photo_access"
    override val access = PluginAccess.SENSITIVE_READ
    override val definition = ToolDefinition(
        id, "Check whether Android has granted this app photo library access; never open photos.",
        JSONObject("""{"type":"object","properties":{},"additionalProperties":false}""")
    )
    override suspend fun execute(arguments: JSONObject): String {
        val permission = if (Build.VERSION.SDK_INT >= 33)
            Manifest.permission.READ_MEDIA_IMAGES else Manifest.permission.READ_EXTERNAL_STORAGE
        val granted = context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
        return JSONObject().put("permission_granted", granted)
            .put("photo_contents_read", false)
            .put("note", "Photo selection and scoped image reading require a separate explicit user action.")
            .toString()
    }
}

class EmailAccessPlugin : BasePlugin {
    override val id = "device_email_access"
    override val access = PluginAccess.EXTERNAL_COMMUNICATION
    override val definition = ToolDefinition(
        id, "Check whether an email connector is configured; does not read, draft or send email.",
        JSONObject("""{"type":"object","properties":{},"additionalProperties":false}""")
    )
    override suspend fun execute(arguments: JSONObject): String =
        JSONObject().put("email_connector_configured", false)
            .put("message", "Email connector is not implemented in Clean V2; no email accessed or sent.")
            .toString()
}

class SettingsAccessPlugin(private val context: Context) : BasePlugin {
    override val id = "device_settings_access"
    override val access = PluginAccess.SENSITIVE_READ
    override val definition = ToolDefinition(
        id, "Read this app's package identifier and Android version only; no settings modification.",
        JSONObject("""{"type":"object","properties":{},"additionalProperties":false}""")
    )
    override suspend fun execute(arguments: JSONObject): String =
        JSONObject().put("package_name", context.packageName)
            .put("android_sdk", Build.VERSION.SDK_INT)
            .put("settings_modified", false).toString()
}
