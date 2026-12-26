package org.ecangi.agent.cleanv2.components

import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.ecangi.agent.cleanv2.tr
import org.ecangi.agent.iaaa.schedule.ScheduleStore
import org.ecangi.agent.iaaa.schedule.ScheduledWorker

/** A reminder that the phone will not show is no reminder: Eagle asks for the permission itself, with one button. */
internal object NotificationBar {
    /** Only when something is really waiting to appear and the phone would block it. */
    fun needed(waiting: List<ScheduleStore.Entry>, blocked: String?): Boolean =
        blocked != null && waiting.any { it.enabled }

    /** Android shows its own question only for the missing permission; anything else is a switch in its settings. */
    fun canAsk(blocked: String?, sdk: Int): Boolean =
        blocked == "POST_NOTIFICATIONS_DENIED" && sdk >= Build.VERSION_CODES.TIRAMISU

    fun openSettings(context: Context) = runCatching {
        context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

/** [busy] changes when a turn ends, so a reminder set a moment ago is noticed at once. */
@Composable
internal fun notificationBar(busy: Boolean) {
    val context = LocalContext.current.applicationContext
    var asked by remember { mutableIntStateOf(0) }
    var blocked by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(busy, asked) {
        blocked = withContext(Dispatchers.IO) { runCatching {
            ScheduledWorker.notificationBlockReason(context)
                .takeIf { NotificationBar.needed(ScheduledWorker.store(context).all(), it) }
        }.getOrNull() }
    }
    val screen = LocalLifecycleOwner.current
    DisposableEffect(screen) {   // he may come back from the phone's settings with the switch on
        val back = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) asked++ }
        screen.lifecycle.addObserver(back)
        onDispose { screen.lifecycle.removeObserver(back) }
    }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        asked++
        if (!granted) NotificationBar.openSettings(context)
    }
    if (blocked != null) Button(onClick = {
        if (NotificationBar.canAsk(blocked, Build.VERSION.SDK_INT))
            ask.launch("android.permission.POST_NOTIFICATIONS")
        else NotificationBar.openSettings(context)
    }, modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)
        .testTag("eagle-allow-notifications")) {
        Icon(Icons.Default.Notifications, contentDescription = null)
        Text(tr("اسمح بالإشعارات ليظهر تذكيرك"))
    }
}
