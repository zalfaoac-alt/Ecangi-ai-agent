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

        /** Only a confirmed, persisted cancellation may trigger the confirmation. */
        fun stopAndConfirm(
            controller: BackgroundTaskController, taskId: String, onStopped: () -> Unit
        ): Boolean {
            val stopped = stopTask(controller, taskId)
            if (BackgroundTaskNotifier.shouldConfirmStop(stopped)) onStopped()
            return stopped
        }
    }
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != BackgroundTaskNotifier.STOP_ACTION) return
        val taskId = intent.getStringExtra(BackgroundTaskNotifier.EXTRA_TASK_ID)
            ?.takeIf { it.matches(Regex("[a-fA-F0-9-]{36}")) } ?: return
        val async = goAsync()
        val app = context.applicationContext
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val notifier = BackgroundTaskNotifier(app)
                if (!stopAndConfirm(BackgroundTaskController(app), taskId, {
                    notifier.showStopped(taskId)
                })) notifier.clear(taskId)
            } finally { async.finish() }
        }
    }
}
