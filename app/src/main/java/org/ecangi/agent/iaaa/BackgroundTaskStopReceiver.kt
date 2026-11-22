package org.ecangi.agent.iaaa

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** Non-exported receiver. Cancellation persists before WorkManager cancellation. */
class BackgroundTaskStopReceiver : BroadcastReceiver() {
    companion object {
        fun stopTask(controller: BackgroundTaskController, taskId: String): Boolean =
            controller.stop(taskId)
    }
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != BackgroundTaskNotifier.STOP_ACTION) return
        val taskId = intent.getStringExtra(BackgroundTaskNotifier.EXTRA_TASK_ID)
            ?.takeIf { it.matches(Regex("[a-fA-F0-9-]{36}")) } ?: return
        val async = goAsync()
        val app = context.applicationContext
        CoroutineScope(Dispatchers.IO).launch {
            try {
                stopTask(BackgroundTaskController(app), taskId)
                BackgroundTaskNotifier(app).clear(taskId)
            } finally { async.finish() }
        }
    }
}
