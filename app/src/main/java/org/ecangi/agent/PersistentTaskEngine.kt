package org.ecangi.agent

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.Instant
import java.util.UUID

enum class TaskState { QUEUED, RUNNING, COMPLETED, FAILED }

data class PersistentTask(
    val id: String,
    val request: String,
    val state: TaskState,
    val createdAt: String,
    val updatedAt: String,
    val error: String? = null
)

class PersistentTaskEngine(context: Context) {
    private val directory = context.filesDir
    private val tasksFile = File(directory, "ignacio-tasks-v1.json")
    private val eventsFile = File(directory, "ignacio-task-events-v1.json")
    private val lock = Any()

    fun enqueue(request: String): PersistentTask = synchronized(lock) {
        require(request.isNotBlank() && request.length <= 8000) { "Task request must be 1-8000 characters" }
        val tasks = readArray(tasksFile)
        require(tasks.length() < 500) { "Task storage limit reached" }
        val now = Instant.now().toString()
        val id = UUID.randomUUID().toString()
        val task = JSONObject()
            .put("id", id).put("request", request).put("state", TaskState.QUEUED.name)
            .put("createdAt", now).put("updatedAt", now).put("error", JSONObject.NULL)
        tasks.put(task)
        writeArray(tasksFile, tasks)
        check(readArray(tasksFile).let { saved -> (0 until saved.length()).any { listOf("id", "request", "state", "createdAt", "updatedAt", "error").all { key -> saved.getJSONObject(it).has(key) && saved.getJSONObject(it).opt(key) == task.opt(key) } } }) { "READ_AFTER_WRITE_FAILED: enqueue" }
        appendEvent(id, "QUEUED", "Task persisted before execution")
        toTask(task)
    }

    fun list(): List<PersistentTask> = synchronized(lock) {
        val array = readArray(tasksFile)
        (0 until array.length()).map { toTask(array.getJSONObject(it)) }
    }

    fun events(taskId: String): List<String> = synchronized(lock) {
        val array = readArray(eventsFile)
        (0 until array.length()).map { array.getJSONObject(it) }
            .filter { it.getString("taskId") == taskId }
            .map { it.toString() }
    }

    // Interrupted RUNNING tasks are re-queued; never falsely marked completed.
    fun recoverInterrupted(): Int = synchronized(lock) {
        val tasks = readArray(tasksFile)
        var count = 0
        for (i in 0 until tasks.length()) {
            val task = tasks.getJSONObject(i)
            if (task.getString("state") == TaskState.RUNNING.name) {
                UnifiedStateMachine.requireTransition(TaskState.RUNNING, TaskState.QUEUED)
                task.put("state", TaskState.QUEUED.name)
                task.put("updatedAt", Instant.now().toString())
                count++
            }
        }
        if (count > 0) {
            writeArray(tasksFile, tasks)
            for (i in 0 until tasks.length()) {
                val task = tasks.getJSONObject(i)
                if (task.getString("state") == TaskState.QUEUED.name &&
                    !hasEvent(task.getString("id"), "RECOVERED")) {
                    appendEvent(task.getString("id"), "RECOVERED", "Interrupted task queued for explicit retry")
                }
            }
        }
        count
    }

    fun start(id: String): PersistentTask = transition(id, setOf(TaskState.QUEUED), TaskState.RUNNING, null)

    fun finish(id: String, result: AgentResult): PersistentTask = synchronized(lock) {
        // Persist the execution log before marking a task complete.
        result.steps.forEach { appendEvent(id, "EXECUTION", it.take(12000)) }
        val failed = !result.succeeded || result.steps.any {
            it.contains("status=FAILED") || it.contains("status=PLAN_VALIDATION_FAILED") || it.contains("PLAN_VALIDATION_FAILED") || it.contains("status=FAILED tool")
        }
        transition(id, setOf(TaskState.RUNNING), if (failed) TaskState.FAILED else TaskState.COMPLETED,
            if (failed) result.answer.take(2000) else null)
    }

    fun fail(id: String, message: String): PersistentTask = transition(
        id, setOf(TaskState.RUNNING), TaskState.FAILED, message.take(2000)
    )

    private fun transition(id: String, allowed: Set<TaskState>, next: TaskState, error: String?): PersistentTask =
        synchronized(lock) {
            val tasks = readArray(tasksFile)
            val index = (0 until tasks.length()).firstOrNull {
                tasks.getJSONObject(it).getString("id") == id
            } ?: error("Unknown task id: $id")
            val task = tasks.getJSONObject(index)
            val current = TaskState.valueOf(task.getString("state"))
            require(current in allowed) { "Invalid task transition: $current -> $next" }
            UnifiedStateMachine.requireTransition(current, next)
            task.put("state", next.name).put("updatedAt", Instant.now().toString())
                .put("error", error ?: JSONObject.NULL)
            writeArray(tasksFile, tasks)
            val persisted = readArray(tasksFile)
            check((0 until persisted.length()).any { listOf("id", "request", "state", "createdAt", "updatedAt", "error").all { key -> persisted.getJSONObject(it).has(key) && persisted.getJSONObject(it).opt(key) == task.opt(key) } }) { "READ_AFTER_WRITE_FAILED: task transition" }
            appendEvent(id, next.name, error ?: "State transition persisted")
            toTask(task)
        }

    private fun hasEvent(id: String, type: String): Boolean {
        val events = readArray(eventsFile)
        return (0 until events.length()).any {
            val event = events.getJSONObject(it)
            event.getString("taskId") == id && event.getString("type") == type
        }
    }

    private fun appendEvent(id: String, type: String, detail: String) {
        val events = readArray(eventsFile)
        events.put(JSONObject().put("taskId", id).put("type", type)
            .put("at", Instant.now().toString()).put("detail", detail))
        writeArray(eventsFile, events)
    }

    private fun readArray(file: File): JSONArray =
        if (file.exists()) JSONArray(file.readText(Charsets.UTF_8)) else JSONArray()

    private fun writeArray(file: File, value: JSONArray) {
        val temp = File(directory, file.name + ".tmp")
        temp.writeText(value.toString(), Charsets.UTF_8)
        check(temp.renameTo(file)) { "Failed to persist ${file.name}" }
        UnifiedStateMachine.requireVerifiedWrite(value.toString(), readArray(file).toString(), file.name)
    }

    private fun toTask(json: JSONObject) = PersistentTask(
        id = json.getString("id"),
        request = json.getString("request"),
        state = TaskState.valueOf(json.getString("state")),
        createdAt = json.getString("createdAt"),
        updatedAt = json.getString("updatedAt"),
        error = json.optString("error").takeIf { it.isNotEmpty() && it != "null" }
    )
}
