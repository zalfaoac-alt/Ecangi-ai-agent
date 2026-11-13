package org.ecangi.agent

import android.content.Context
import androidx.room.withTransaction
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/** Executes exactly one persisted task; both foreground service and WorkManager use this boundary. */
object AgentTaskRunner {
    private val active = ConcurrentHashMap.newKeySet<String>()
    fun isActive(taskId: String): Boolean = taskId in active

    suspend fun run(context: Context, taskId: String): TaskState? {
        if (!active.add(taskId)) return null
        val app = context.applicationContext
        val engine = PersistentTaskEngine(app)
        try {
            SovereignMigration.ensure(app)
            val dao = SovereignDatabase.get(app).dao()
            var task = dao.task(taskId) ?: return null
            if (task.state == TaskState.RUNNING.name) {
                if (engine.requeueSafeInterrupted(taskId) == 0) {
                    engine.recoverInterrupted(taskId)
                    return TaskState.FAILED
                }
                task = dao.task(taskId) ?: return null
            }
            if (task.state != TaskState.QUEUED.name) return null
            EngineControls(app).checkNetwork()
            engine.start(taskId)
            val provider = ProviderSettings(app)
            val key = provider.key(app)
            check(key.isNotBlank()) { "Selected provider key unavailable" }
            val registry = AgentToolRegistry(listOf(
                ClockTool(), LocalNotesTool(app), TaskQueryTool(app), ArithmeticTool(),
                SaveMemoryTool(app), ReadMemoryTool(app),
                SystemTool(app, "open_app"), SystemTool(app, "set_alarm"),
                WebSearchTool(provider.tavilyKey(), app), WebAutomationTool(app),
                DeepResearchTool(app, provider.tavilyKey()),
                CareerAndProjectTool(app, provider.tavilyKey()),
                SendSMSTool(app), MakeCallTool(app), ContactsTool(app)
            ))
            val history = if (task.chatId.isNotBlank())
                RoomChatRepository(app).read(task.chatId).first().takeLast(8)
            else emptyList()
            val result = AgentRuntime(
                transport = provider.transport(), tools = registry,
                actionGuard = HighRiskActionGuard(app, taskId), context = app
            ).execute(key, task.request, history, taskId = taskId)
            val completed = SovereignDatabase.get(app).withTransaction {
                val finished = engine.finish(taskId, result)
                if (task.chatId.isNotBlank()) RoomChatRepository(app).append(
                    task.chatId, ChatLine("assistant", result.answer))
                finished
            }
            if (completed.state == TaskState.COMPLETED) {
                runCatching {
                    LongTermMemory(dao).remember(task.request, result.answer, task.chatId, taskId)
                } // Memory failure never changes the committed task outcome.
            }
            return completed.state
        } catch (e: CancellationException) {
            // Android/WorkManager cancellation must not discard a safe completed stage.
            withContext(NonCancellable) {
                if (engine.requeueSafeInterrupted(taskId) == 1) {
                    runCatching { SwarmRecoveryWorker.schedule(app) }
                } else {
                    runCatching { engine.recoverInterrupted(taskId) }
                }
            }
            throw e
        } catch (e: Exception) {
            val retryable = e is IOException || e is AllProvidersUnavailableException ||
                e is GroqHttpException && e.statusCode in setOf(429, 500, 502, 503, 504) ||
                e is ProviderHttpException && e.statusCode in setOf(429, 500, 502, 503, 504)
            if (retryable && engine.requeueSafeInterrupted(taskId) == 1) {
                SwarmRecoveryWorker.schedule(app)
                return TaskState.QUEUED
            }
            runCatching { engine.fail(taskId,
                SecretRedactor.sanitizeErrorMessage(e.message.orEmpty()).take(300)) }
            return TaskState.FAILED
        } finally {
            active.remove(taskId)
        }
    }
}
