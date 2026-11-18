package org.ecangi.agent.cleanv2

import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** User-controlled plugin preferences. Enabled does not mean Android permission granted. */
object PluginHubPreferences {
    private const val PREFS = "ignacio_plugin_hub"
    val ids = listOf(
        "device_photo_access", "device_notifications", "device_notification_permission",
        "device_settings_access", "device_open_settings", "device_email_access"
    )
    fun enabled(context: Context, id: String): Boolean =
        id in ids && context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(id, false)
    fun setEnabled(context: Context, id: String, enabled: Boolean) {
        require(id in ids)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(id, enabled).apply()
    }
}

@Composable
fun PluginManagementHub(context: Context, onClose: () -> Unit) {
    val items = listOf(
        Triple("device_photo_access", "Local photos", "Requires Android media permission"),
        Triple("device_notifications", "Notification previews", "Requires notification listener access"),
        Triple("device_notification_permission", "Notification access settings", "Opens system consent screen"),
        Triple("device_settings_access", "System information", "Read-only information"),
        Triple("device_open_settings", "App permissions", "Opens app settings after approval"),
        Triple("device_email_access", "Email connector", "Not configured: mailbox access unavailable")
    )
    var refresh by remember { mutableIntStateOf(0) }
    BackHandler { onClose() }
    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Button(onClick = onClose, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Text("Back to Chat")
        }
        Spacer(Modifier.height(12.dp))
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Plugin Management", style = MaterialTheme.typography.titleLarge)
        Text("Enabling a plugin does not grant Android permissions. Sensitive calls still require separate approval.")
        items.forEach { (id, label, description) ->
            key(id, refresh) {
                val enabled = PluginHubPreferences.enabled(context, id)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text(label, style = MaterialTheme.typography.titleMedium)
                        Text(description, style = MaterialTheme.typography.bodySmall)
                    }
                    Switch(checked = enabled, onCheckedChange = {
                        PluginHubPreferences.setEnabled(context, id, it)
                        refresh++
                    })
                }
                if (id == "device_notifications" || id == "device_photo_access") {
                    TextButton(onClick = {
                        val action = if (id == "device_notifications")
                            Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS
                        else Settings.ACTION_APPLICATION_DETAILS_SETTINGS
                        val intent = Intent(action)
                        if (id == "device_photo_access") intent.data =
                            android.net.Uri.parse("package:" + context.packageName)
                        runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    }) { Text("Connect in Android settings") }
                }
            }
        }
        HorizontalDivider()
        Text("Approval policy", style = MaterialTheme.typography.titleMedium)
        Text("Auto-Allow: arithmetic, time, public web search, public page reading, Ignacio private file reading.")
        Text("Approval-Gated: saving or deleting files, sensitive media or notification reads, and opening system settings. Sending email and external app control are unavailable.")
        Text("Sensitive permissions cannot be downgraded in this screen.")
        Text("Voice: push-to-talk only. Continuous wake-word listening is not available in this build.")
        }
    }
}
