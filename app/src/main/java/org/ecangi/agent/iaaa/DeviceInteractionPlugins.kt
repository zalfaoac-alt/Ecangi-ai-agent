package org.ecangi.agent.iaaa

import android.content.Context
import android.content.Intent
import android.provider.Settings
import org.ecangi.agent.GlobalNotifications
import org.json.JSONArray
import org.json.JSONObject

/** Bounded, explicitly consent-gated read of notification metadata. */
class NotificationInboxPlugin : BasePlugin {
    override val id = "device_notifications"
    override val access = PluginAccess.SENSITIVE_READ
    override val definition = ToolDefinition(
        id,
        "Read up to 20 recent Android notification previews after explicit approval; never reply, dismiss or act.",
        JSONObject("""{"type":"object","properties":{"limit":{"type":"integer","minimum":1,"maximum":20}},"additionalProperties":false}""")
    )
    override suspend fun execute(arguments: JSONObject): String {
        val limit = arguments.optInt("limit", 10).coerceIn(1, 20)
        val items = JSONArray()
        GlobalNotifications.getLatestNotifications().take(limit).forEach {
            items.put(JSONObject().put("package", it.packageName.take(120))
                .put("title", it.title.take(160))
                .put("preview", it.text.take(240))
                .put("posted_at", it.postedAt))
        }
        return JSONObject().put("items", items).put("count", items.length())
            .put("external_actions_performed", false).toString()
    }
}

/** Opens the system consent screen; no accessibility service is enabled automatically. */
class NotificationPermissionPlugin(private val context: Context) : BasePlugin {
    override val id = "device_notification_permission"
    override val access = PluginAccess.DEVICE_WRITE
    override val definition = ToolDefinition(
        id, "Open Android notification access settings after explicit approval; user must grant access manually.",
        JSONObject("""{"type":"object","properties":{},"additionalProperties":false}""")
    )
    override suspend fun execute(arguments: JSONObject): String {
        val intent = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        return JSONObject().put("settings_opened", true)
            .put("permission_granted_by_agent", false).toString()
    }
}
