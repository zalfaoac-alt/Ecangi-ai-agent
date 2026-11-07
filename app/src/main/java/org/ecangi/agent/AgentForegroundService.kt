package org.ecangi.agent

import android.app.*
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.*
import java.util.concurrent.atomic.AtomicBoolean

/**
 * User-initiated foreground execution. Android may still stop this service under OS restrictions.
 * Interrupted tasks are requeued from their last durable checkpoint; completed side effects
 * must never be automatically replayed without a new explicit approval.
 */
class AgentForegroundService : Service() {
    companion object {
        const val EXTRA_TASK_ID = "task_id"
        const val EXTRA_CONVERSATION_ID = "conversation_id"
        private const val CHANNEL = "ignacio-agent-active-v2"
        private const val NOTIFICATION_ID = 2010
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val running = AtomicBoolean(false)
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val notifications = getSystemService(NotificationManager::class.java)
        notifications.createNotificationChannel(NotificationChannel(CHANNEL,
            "Ignacio background tasks", NotificationManager.IMPORTANCE_LOW))
        val notice = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_popup_sync)
            .setContentTitle("Ignacio AI agent")
            .setContentText("إجناسيو يعمل على مهمتك الآن...")
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 29)
            startForeground(NOTIFICATION_ID, notice, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        else startForeground(NOTIFICATION_ID, notice)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!running.compareAndSet(false, true)) return START_STICKY
        scope.launch {
            try {
                val db = AgentTaskDatabase.get(applicationContext).tasks()
                val id = intent?.getStringExtra(EXTRA_TASK_ID)
                val conversationId = intent?.getStringExtra(EXTRA_CONVERSATION_ID)
                if (!id.isNullOrBlank() && !conversationId.isNullOrBlank() && db.get(id) == null) {
                    val existing = AgentProcessState.tasks(applicationContext).list().firstOrNull { it.id == id }
                    if (existing != null) {
                        val provider = getSharedPreferences("ignacio-providers-v1", MODE_PRIVATE)
                            .getString("llm", "GROQ") ?: "GROQ"
                        db.upsert(TaskStateEntity(id, conversationId, existing.request, provider,
                            "QUEUED", 0, "", System.currentTimeMillis()))
                    }
                }
                AgentProcessState.recoverOnce(AgentProcessState.tasks(applicationContext))
                for (task in db.pending()) {
                    if (!isActive) break
                    runTask(task)
                }
            } catch (error: Exception) {
                android.util.Log.e("IgnacioService", "Service processing error", error)
            } finally {
                running.set(false)
                stopSelf(startId)
            }
        }
        return START_STICKY
    }

    private fun runTask(task: TaskStateEntity) {
        val dao = AgentTaskDatabase.get(applicationContext).tasks()
        val engine = AgentProcessState.tasks(applicationContext)
        val store = AgentProcessState.chats(applicationContext)
        fun checkpoint(status: String, step: Int, outputs: String) {
            dao.upsert(task.copy(status = status, currentStep = step,
                outputs = outputs.take(16000), updatedAt = System.currentTimeMillis()))
        }
        try {
            if (task.currentStep > 0) {
                // Tool side effects cannot safely be replayed from an incomplete model transcript.
                checkpoint("AWAITING_REVIEW", task.currentStep, task.outputs +
                    "\nInterrupted execution needs user review before continuing.")
                return
            }
            engine.start(task.taskId)
            checkpoint("RUNNING", 0, "")
            val memory = LocalMemoryRepository(applicationContext)
            memory.syncConversation(task.conversationId, store.read(task.conversationId))
            val history = memory.context(task.conversationId, task.request)
            val research = memory.recentResearchContext(task.conversationId)
            val groq = GroqKeyStore(applicationContext)
            val gemini = GroqKeyStore(applicationContext, "gemini-key.enc", "ignacio-gemini-key-v1")
            val search = GroqKeyStore(applicationContext, "tavily-key.enc", "ignacio-tavily-key-v1")
            val outcome = AgentRuntime(
                transport = if (task.provider == "GEMINI") GeminiProvider() else GroqTransport(),
                tools = AgentToolRegistry(listOf(
                    ClockTool(), LocalNotesTool(applicationContext),
                    ContactsReadAdapter(applicationContext), DeviceStatusAdapter(applicationContext),
                    SovereignToolAdapter(ReadSMSLogTool(applicationContext)),
                    SovereignToolAdapter(SendSMSTool(applicationContext)),
                    SovereignToolAdapter(MakeCallTool(applicationContext)),
                    TaskQueryTool(applicationContext), ArithmeticTool(),
                    NotificationTool(applicationContext),
                    WebSearchTool(readKey = { search.read() },
                        onResearch = { query, results ->
                            memory.recordResearch(task.conversationId, query, results)
                        })
                ), approval = AgentApprovalCoordinator::request),
                onCheckpoint = { step, output -> checkpoint("RUNNING", step, output) }
            ).execute(if (task.provider == "GEMINI") gemini.read() else groq.read(),
                task.request, history, research)
            engine.finish(task.taskId, outcome)
            checkpoint(if (outcome.succeeded) "COMPLETED" else "FAILED",
                dao.get(task.taskId)?.currentStep ?: 0, outcome.steps.joinToString("\n"))
            store.append(task.conversationId, ChatLine("assistant", outcome.answer))
            memory.syncConversation(task.conversationId, store.read(task.conversationId))
        } catch (error: Exception) {
            android.util.Log.e("IgnacioService", "Task failed: ${task.taskId}", error)
            checkpoint("FAILED", dao.get(task.taskId)?.currentStep ?: 0,
                error.message ?: "Unknown execution error")
            runCatching { engine.fail(task.taskId, error.message ?: "Background task failed") }
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
