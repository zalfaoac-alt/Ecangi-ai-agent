package org.ecangi.agent.iaaa

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.content.pm.PackageManager
import android.os.Build
import android.provider.MediaStore
import android.provider.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * Device connectors. The registry gates every invocation before these methods run.
 * No destructive operation is exposed. Queries are bounded and metadata-only.
 */
internal object PhotoMetadataHeuristics {
    fun signature(name: String, bytes: Long): String = name.lowercase() + ":" + bytes
    fun temporaryName(name: String): Boolean =
        name.contains("temp", true) || name.contains("cache", true)
}

class PhotoAccessPlugin(private val context: Context) : BasePlugin {
    override val id = "device_photo_access"
    override val access = PluginAccess.SENSITIVE_READ
    override val definition = ToolDefinition(
        id, "Inspect up to 100 accessible local image metadata records. Suggest possible duplicates by name, size and date; never delete.",
        JSONObject("""{"type":"object","properties":{"limit":{"type":"integer","minimum":1,"maximum":100}},"additionalProperties":false}""")
    )

    override suspend fun execute(arguments: JSONObject): String = withContext(Dispatchers.IO) {
        val limit = arguments.optInt("limit", 40).coerceIn(1, 100)
        val permission = if (Build.VERSION.SDK_INT >= 33)
            Manifest.permission.READ_MEDIA_IMAGES else Manifest.permission.READ_EXTERNAL_STORAGE
        val granted = context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
        if (!granted) return@withContext JSONObject()
            .put("permission_granted", false)
            .put("action_required", "Grant photo access in Android settings or select photos using system picker.")
            .put("items", JSONArray()).toString()

        val projection = arrayOf(
            MediaStore.Images.Media._ID,
            MediaStore.Images.Media.DISPLAY_NAME,
            MediaStore.Images.Media.SIZE,
            MediaStore.Images.Media.DATE_MODIFIED
        )
        val items = JSONArray()
        val signatures = HashMap<String, Int>(limit)
        context.contentResolver.query(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            projection, null, null,
            "${MediaStore.Images.Media.DATE_MODIFIED} DESC"
        )?.use { cursor ->
            val idCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
            val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DISPLAY_NAME)
            val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.SIZE)
            val dateCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_MODIFIED)
            while (items.length() < limit && cursor.moveToNext()) {
                val name = cursor.getString(nameCol).orEmpty().take(120)
                val size = cursor.getLong(sizeCol)
                val signature = PhotoMetadataHeuristics.signature(name, size)
                val possibleDuplicate = signatures.containsKey(signature)
                signatures[signature] = (signatures[signature] ?: 0) + 1
                items.put(JSONObject()
                    .put("id", cursor.getLong(idCol))
                    .put("name", name)
                    .put("bytes", size)
                    .put("modified_epoch_seconds", cursor.getLong(dateCol))
                    .put("possible_duplicate_metadata_only", possibleDuplicate)
                    .put("temporary_name_hint", name.contains("temp", true) || name.contains("cache", true)))
            }
        }
        JSONObject().put("permission_granted", true)
            .put("items", items)
            .put("duplicate_detection", "Unverified metadata heuristic; never use as deletion evidence.")
            .put("deleted", false).toString()
    }
}

class EmailAccessPlugin : BasePlugin {
    override val id = "device_email_access"
    override val access = PluginAccess.SENSITIVE_READ
    override val definition = ToolDefinition(
        id, "Report Android email integration capabilities; no mailbox is read or sent.",
        JSONObject("""{"type":"object","properties":{},"additionalProperties":false}""")
    )
    override suspend fun execute(arguments: JSONObject): String =
        JSONObject().put("local_mailbox_access", false)
            .put("requires", "User-authorized email provider OAuth/API; Android has no universal email inbox or label API.")
            .put("read", false).put("sent", false).toString()
}

class SettingsAccessPlugin(private val context: Context) : BasePlugin {
    override val id = "device_settings_access"
    override val access = PluginAccess.SENSITIVE_READ
    override val definition = ToolDefinition(
        id, "Inspect Android version and available user-controlled settings pages; never silently toggle system settings.",
        JSONObject("""{"type":"object","properties":{},"additionalProperties":false}""")
    )
    override suspend fun execute(arguments: JSONObject): String =
        JSONObject().put("package_name", context.packageName)
            .put("android_sdk", Build.VERSION.SDK_INT)
            .put("settings_intent", Settings.ACTION_SETTINGS)
            .put("settings_modified", false).toString()
}

/** A separately gated operation opens Android's own settings UI, never toggles it silently. */
class OpenSystemSettingsPlugin(private val context: Context) : BasePlugin {
    override val id = "device_open_settings"
    override val access = PluginAccess.DEVICE_WRITE
    override val definition = ToolDefinition(
        id, "After explicit user approval, open this app\'s Android settings for manual permission changes.",
        JSONObject("""{"type":"object","properties":{},"additionalProperties":false}""")
    )
    override suspend fun execute(arguments: JSONObject): String = withContext(Dispatchers.Main) {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + context.packageName))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        JSONObject().put("settings_ui_opened", true)
            .put("settings_modified", false).toString()
    }
}
