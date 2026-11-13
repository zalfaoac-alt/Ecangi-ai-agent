package org.ecangi.agent

import android.content.Context
import androidx.room.withTransaction
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import java.util.UUID

enum class TaskState { QUEUED, RUNNING, COMPLETED, FAILED }
data class PersistentTask(val id: String, val request: String, val state: TaskState,
    val createdAt: String, val updatedAt: String, val error: String? = null, val chatId: String = "")

/** Room-only facade. Initialization must succeed before any task operation. */
class PersistentTaskEngine(private val context: Context) {
    private val dao: SovereignDao
    init {
        dao = SovereignDatabase.get(context).dao()
    }
    private fun TaskStateEntity.toTask() = PersistentTask(id, request, TaskState.valueOf(state),
        createdAt, updatedAt, error, chatId)
    suspend fun enqueue(request: String): PersistentTask = withContext(Dispatchers.IO) {
        require(request.isNotBlank() && request.length <= 8000)
        val now = Instant.now().toString()
        val task = TaskStateEntity(UUID.randomUUID().toString(), request, TaskState.QUEUED.name, now, now, null)
        SovereignDatabase.getContextTransaction(dao) {
            check(dao.totalTasks() < 500) { "Task storage limit reached" }
            dao.insertTask(task)
            dao.appendEvent(task.id, "QUEUED", "Task persisted before execution")
        }
        check(dao.task(task.id) == task) { "READ_AFTER_WRITE_FAILED: enqueue" }
        runCatching { SwarmRecoveryWorker.schedule(context) }
        task.toTask()
    }
    suspend fun enqueueWithMessage(chatId: String, request: String): PersistentTask = withContext(Dispatchers.IO) {
        require(request.isNotBlank() && request.length <= 8000)
        val db = SovereignDatabase.get(context)
        val now = Instant.now().toString()
        val entity = TaskStateEntity(UUID.randomUUID().toString(), request, TaskState.QUEUED.name, now, now, null, chatId)
        db.withTransaction {
            check(dao.totalTasks() < 500) { "Task storage limit reached" }
            val conversation = dao.conversation(chatId) ?: error("Missing chat")
            dao.insertTask(entity)
            dao.appendEvent(entity.id, "QUEUED", "Task persisted with chat message")
            dao.insertChatLine(ChatLineEntity(chatId, dao.chatCount(chatId) + 1, "user", request))
            dao.updateConversation(conversation.copy(
                updatedAt = System.currentTimeMillis(),
                title = if (conversation.title == "New chat") request.take(60) else conversation.title
            ))
        }
        check(dao.task(entity.id) == entity) { "READ_AFTER_WRITE_FAILED: enqueue" }
        runCatching { SwarmRecoveryWorker.schedule(context) }
        entity.toTask()
    }
    fun list(): Flow<List<PersistentTask>> = dao.allTasks().map { rows -> rows.map { it.toTask() } }
    suspend fun recordEvent(id: String, type: String, detail: String) = withContext(Dispatchers.IO) {
        SovereignDatabase.getContextTransaction(dao) {
            check(dao.task(id)?.state == TaskState.RUNNING.name)
            dao.appendEvent(id, type, detail.take(2000))
        }
    }
    suspend fun events(taskId: String): List<String> = withContext(Dispatchers.IO) {
        dao.eventsFor(taskId).map {
            org.json.JSONObject().put("taskId", it.taskId).put("type", it.type)
                .put("at", it.at).put("detail", it.detail).toString()
        }
    }
    /**
     * Only stages containing model inference can be safely replayed.
     * Once tools may have been invoked, uncertainty requires explicit review.
     */
    suspend fun requeueSafeInterrupted(taskId: String): Int = withContext(Dispatchers.IO) {
        var restored = 0
        SovereignDatabase.getContextTransaction(dao) {
            val task = dao.task(taskId)
            val checkpoint = dao.swarmCheckpoint(taskId)
            if (task?.state == TaskState.RUNNING.name && checkpoint?.goal == task.request &&
                SafeSwarmStages.canResume(checkpoint.stage)) {
                UnifiedStateMachine.requireTransition(TaskState.RUNNING, TaskState.QUEUED)
                dao.updateTask(task.copy(state = TaskState.QUEUED.name,
                    updatedAt = Instant.now().toString(), error = null))
                dao.appendEvent(taskId, "SAFE_SWARM_RESUME",
                    "Resuming inference from persisted stage " + checkpoint.stage)
                restored = 1
            }
        }
        restored
    }

    suspend fun recoverInterrupted(taskId: String): Int = withContext(Dispatchers.IO) {
        require(taskId.isNotBlank()) { "Missing task id for interrupted recovery" }
        var recovered = 0
        SovereignDatabase.getContextTransaction(dao) {
            val task = dao.task(taskId)
            if (task?.state == TaskState.RUNNING.name) {
                UnifiedStateMachine.requireTransition(TaskState.RUNNING, TaskState.FAILED)
                dao.updateTask(task.copy(
                    state = TaskState.FAILED.name,
                    updatedAt = Instant.now().toString(),
                    error = "INTERRUPTED_REQUIRES_EXPLICIT_REVIEW"
                ))
                dao.appendEvent(taskId, "INTERRUPTED",
                    "Execution interrupted; external effects uncertain; explicit review required")
                recovered = 1
            }
        }
        recovered
    }
    suspend fun start(id: String): PersistentTask = transition(id, setOf(TaskState.QUEUED), TaskState.RUNNING, null)
    suspend fun finish(id: String, result: AgentResult): PersistentTask = withContext(Dispatchers.IO) {
        val failed = !result.succeeded || result.steps.any {
            it.contains("status=FAILED") || it.contains("PLAN_VALIDATION_FAILED")
        }
        val next = if (failed) TaskState.FAILED else TaskState.COMPLETED
        SovereignDatabase.getContextTransaction(dao) {
            val current = dao.task(id) ?: error("Unknown task id: $id")
            check(current.state == TaskState.RUNNING.name)
            result.steps.forEach { dao.appendEvent(id, "EXECUTION", it.take(12000)) }
            UnifiedStateMachine.requireTransition(TaskState.RUNNING, next)
            dao.updateTask(current.copy(state = next.name, updatedAt = Instant.now().toString(),
                error = if (failed) result.answer.take(2000) else null))
            dao.appendEvent(id, next.name, if (failed) result.answer.take(2000) else "State transition persisted")
        }
        (dao.task(id) ?: error("Task disappeared")).toTask()
    }
    suspend fun fail(id: String, message: String): PersistentTask =
        transition(id, setOf(TaskState.RUNNING), TaskState.FAILED, message.take(2000))
    private suspend fun transition(id: String, allowed: Set<TaskState>, next: TaskState, error: String?): PersistentTask = withContext(Dispatchers.IO) {
        SovereignDatabase.getContextTransaction(dao) {
            val task = dao.task(id) ?: error("Unknown task id: $id")
            val current = TaskState.valueOf(task.state)
            require(current in allowed) { "Invalid transition $current -> $next" }
            UnifiedStateMachine.requireTransition(current, next)
            dao.updateTask(task.copy(state = next.name, updatedAt = Instant.now().toString(), error = error))
            dao.appendEvent(id, next.name, error ?: "State transition persisted")
        }
        (dao.task(id) ?: error("Task disappeared")).toTask()
    }
}
