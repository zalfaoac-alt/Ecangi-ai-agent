package org.ecangi.agent

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import androidx.room.withTransaction

/** Runs one persisted task independently of Activity lifecycle. */
class AgentForegroundService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var active: Job? = null
    private val engine by lazy { PersistentTaskEngine(applicationContext) }

    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "Ignacio active tasks", NotificationManager.IMPORTANCE_LOW))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action != ACTION_RUN || active?.isActive == true) return START_REDELIVER_INTENT
        val taskId = intent.getStringExtra(EXTRA_TASK_ID) ?: return START_REDELIVER_INTENT
        // Conversation identity is read from persisted task.
        val launch = PendingIntent.getActivity(this, 0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val notification: Notification = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle("Ignacio AI agent")
            .setContentText("Agent task running — tap to review approvals")
            .setContentIntent(launch).setOngoing(true).build()
        if (Build.VERSION.SDK_INT >= 29) startForeground(101, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        else startForeground(101, notification)
        active = scope.launch {
            try {
                SovereignMigration.ensure(applicationContext)
                val task = engine.list().first().firstOrNull { it.id == taskId } ?: return@launch
                val chatId = task.chatId
                if (task.state == TaskState.RUNNING) {
                    engine.recoverInterrupted(taskId)
                    return@launch
                }
                if (task.state != TaskState.QUEUED) return@launch
                EngineControls(applicationContext).checkActive()
                engine.start(taskId)
                val actionGuard = HighRiskActionGuard(applicationContext, taskId)
                val provider = ProviderSettings(applicationContext)
                val key = provider.key(applicationContext)
                check(key.isNotBlank()) { "Selected AI provider key unavailable" }
                val tools = AgentToolRegistry(listOf(ClockTool(), LocalNotesTool(applicationContext),
                    TaskQueryTool(applicationContext), ArithmeticTool(),
                    SaveMemoryTool(applicationContext), ReadMemoryTool(applicationContext), SystemTool(applicationContext, "open_app"),
                    SystemTool(applicationContext, "set_alarm"), WebSearchTool(EngineKeys.TAVILY_API_KEY, applicationContext), WebAutomationTool(applicationContext), DeepResearchTool(applicationContext, EngineKeys.TAVILY_API_KEY), CareerAndProjectTool(applicationContext, EngineKeys.TAVILY_API_KEY), SendSMSTool(applicationContext), MakeCallTool(applicationContext), ContactsTool(applicationContext)))
                // TODO(v2.1.4): introduce token-budgeted context summaries and persistent deduplication receipts.
                val history = if (chatId.isNotBlank()) RoomChatRepository(applicationContext).read(chatId).first()
                    .takeLast(8) else emptyList()
                val selected = provider.selected()
                val primary = AgentRuntime(transport = provider.transport(), tools = tools, actionGuard = actionGuard, context = applicationContext)
                    .execute(key, task.request, history)
                // Fail over only before any tool action: never repeat external effects after uncertainty.
                val result = if (selected == "gemini" && primary.transportError is java.io.IOException &&
                    primary.steps.size == 1 && primary.steps[0] == "status=FAILED transport") {
                    val groqKey = GroqKeyStore(applicationContext, "groq").read()
                    if (groqKey.isNotBlank()) {
                        engine.recordEvent(taskId, "PROVIDER_FALLBACK", "Gemini network failure; attempting Groq")
                        AgentRuntime(transport = GroqTransport(), tools = tools, actionGuard = actionGuard, context = applicationContext)
                            .execute(groqKey, task.request, history)
                    } else primary
                } else primary
                val finished = SovereignDatabase.get(applicationContext).withTransaction {
                    val saved = engine.finish(taskId, result)
                    if (chatId.isNotBlank()) RoomChatRepository(applicationContext).append(chatId,
                        ChatLine("assistant", result.answer))
                    saved
                }
                publishCompletion(taskId, finished.state == TaskState.COMPLETED)
            } catch (e: GroqHttpException) {
                // Determine the specific error message based on the HTTP status code
                val userMessage = when (e.statusCode) {
                    401 -> "خطأ 401: مفتاح Groq API غير صالح أو منتهي الصلاحية."
                    403 -> "خطأ 403: الحساب لا يملك صلاحيات الوصول لهذا النموذج."
                    429 -> "خطأ 429: تم تجاوز حد الاستخدام، يرجى المحاولة لاحقاً."
                    400 -> "خطأ 400: طلب غير صالح (قد يكون اسم النموذج غير مدعوم)."
                    else -> "خطأ Groq API: الكود ${e.statusCode} - التفاصيل: ${e.errorBody}"
                }
                // Use the existing Room chat repository to surface the error.
                runCatching {
                    val chatId = engine.list().first().firstOrNull { it.id == taskId }?.chatId
                    if (!chatId.isNullOrBlank()) {
                        RoomChatRepository(applicationContext).append(chatId, ChatLine("assistant", userMessage))
                    }
                }
                runCatching { engine.fail(taskId, userMessage) }
            } catch (e: Exception) {
                runCatching { engine.fail(taskId, e.message ?: "Service execution failed") }
            } finally { stopForeground(STOP_FOREGROUND_REMOVE); stopSelf(startId) }
        }
        return START_REDELIVER_INTENT
    }

    /** Post completion status after the task and chat result have been persisted. */
    private fun publishCompletion(taskId: String, succeeded: Boolean) {
        val launch = PendingIntent.getActivity(this, 0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val notification = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle("Ignacio AI agent")
            .setContentText(if (succeeded) "Task completed — open chat to view reply"
                else "Task failed — open Tasks for details")
            .setContentIntent(launch)
            .setAutoCancel(true)
            .build()
        val id = 1000 + (taskId.hashCode() and Int.MAX_VALUE) % 1000000
        getSystemService(NotificationManager::class.java).notify(id, notification)
    }

    override fun onDestroy() {
        SovereignApprovalGate.denyPending()
        scope.cancel()
        super.onDestroy()
    }
    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ACTION_RUN = "org.ecangi.agent.RUN_TASK"
        const val EXTRA_TASK_ID = "task_id"
        const val EXTRA_CHAT_ID = "chat_id"
        private const val CHANNEL = "ignacio_tasks"
    }
}
