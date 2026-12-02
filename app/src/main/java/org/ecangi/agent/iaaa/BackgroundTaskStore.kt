package org.ecangi.agent.iaaa

import org.ecangi.agent.iaaa.execution.TaskMachine
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

/** Checkpoints store supported sentences, not fetched page bodies or raw model answers. */
class BackgroundTaskStore(
    privateFilesDir: File,
    private val nowMillis: () -> Long = System::currentTimeMillis
) {
    enum class State { QUEUED, RUNNING, PAUSED, COMPLETED, CANCELLED }
    enum class StepState { PENDING, RUNNING, COMPLETED }

    data class Citation(val text: String, val quote: String, val sourceId: String) {
        init {
            require(text == quote && text.isNotBlank()) { "text_not_quote" }
            require(sourceId.isNotBlank()) { "unknown_source" }
        }
    }
    data class Verified(val citations: List<Citation>, val discarded: Int) {
        init {
            require(citations.isNotEmpty()) { "unverified_claim" }
            require(discarded >= 0)
        }
    }
    data class Step(
        val id: String,
        val instruction: String,
        val state: StepState = StepState.PENDING,
        val citations: List<Citation> = emptyList(),
        val discarded: Int = 0,
        val completedAt: Long? = null
    ) {
        val answer: String? get() = citations.takeIf { it.isNotEmpty() }
            ?.joinToString("\n") { it.text }
    }
    data class Task(
        val id: String,
        val state: State,
        val steps: List<Step>,
        val next: Int = 0,
        val lease: String? = null,
        val errorCode: String? = null
    )

    private val folder = privateFilesDir.canonicalFile
    private val file = File(folder, "background_tasks.json")
    companion object {
        private val lock = Any()
        const val MAX_STEPS = 12
        fun plan(text: String): List<String> {
            val steps = text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
            require(steps.size in 1..MAX_STEPS) { "المهمة تحتاج بين 1 و12 سطراً غير فارغ؛ الحد الأقصى 12 خطوة" }
            require(steps.all { it.length <= 4000 }) { "كل خطوة يجب ألا تتجاوز 4000 حرف" }
            return steps
        }
    }

    fun create(instructions: List<String>): Task = synchronized(lock) {
        require(instructions.size in 1..MAX_STEPS) { "Task must have 1 to 12 steps" }
        require(instructions.all { it.isNotBlank() && it.length <= 4000 })
        val tasks = load().toMutableList()
        val task = Task(UUID.randomUUID().toString(), State.QUEUED,
            instructions.map { Step(UUID.randomUUID().toString(), it) })
        tasks.add(task)
        save(tasks)
        task
    }
    fun list(): List<Task> = synchronized(lock) { load() }
    fun get(id: String): Task? = synchronized(lock) { load().firstOrNull { it.id == id } }
    fun resumable(): List<Task> = list().filter {
        it.state == State.PAUSED || it.state == State.QUEUED || it.state == State.RUNNING
    }

    /**
     * One rule set for every task engine (corrective F02/F07): a move is allowed here only when the phone's task
     * machine allows the same move. The research store keeps its own storage; the transitions are not its own.
     */
    private fun legal(from: TaskMachine.State, event: TaskMachine.Event, to: TaskMachine.State): Boolean =
        TaskMachine.next(from, event) == to
    private fun mState(s: State) = TaskMachine.State.valueOf(s.name)

    fun begin(id: String, workId: String, expectedStepId: String? = null): Step? = update(id) { task ->
        val startable = legal(mState(task.state), TaskMachine.Event.START, TaskMachine.State.RUNNING) ||
            (task.state == State.RUNNING && task.lease == workId)   // the same worker taking its own step again
        if (!startable || task.next !in task.steps.indices ||
            (task.lease != null && task.lease != workId)) return@update task to null
        if (expectedStepId != null && task.steps[task.next].id != expectedStepId)
            return@update task to null
        val steps = task.steps.toMutableList()
        steps[task.next] = steps[task.next].copy(state = StepState.RUNNING)
        task.copy(state = State.RUNNING, steps = steps, lease = workId) to steps[task.next]
    }

    /** Only verified, explicitly delimited sentence fields are durably persisted. */
    fun complete(id: String, workId: String, stepId: String, result: Verified,
                 canCommit: () -> Boolean = { true }): Boolean =
        update(id) { task ->
            if (!canCommit() || task.state != State.RUNNING || task.lease != workId ||
                task.next !in task.steps.indices || task.steps[task.next].id != stepId ||
                task.steps[task.next].state != StepState.RUNNING) return@update task to false
            val last = task.next + 1 == task.steps.size
            // Last step: the whole task is checked (RUNNING→VERIFYING→COMPLETED); otherwise the next step waits (→QUEUED).
            val lawful = if (last) legal(TaskMachine.State.RUNNING, TaskMachine.Event.ALL_DONE, TaskMachine.State.VERIFYING) &&
                legal(TaskMachine.State.VERIFYING, TaskMachine.Event.VERIFIED, TaskMachine.State.COMPLETED)
                else legal(TaskMachine.State.RUNNING, TaskMachine.Event.STEP_DONE, TaskMachine.State.QUEUED)
            if (!lawful) return@update task to false
            val steps = task.steps.toMutableList()
            steps[task.next] = steps[task.next].copy(
                state = StepState.COMPLETED, citations = result.citations,
                discarded = result.discarded, completedAt = nowMillis())
            val next = task.next + 1
            task.copy(steps = steps, next = next, lease = null, errorCode = null,
                state = if (next == steps.size) State.COMPLETED else State.QUEUED) to true
        } ?: false

    fun pause(id: String, workId: String, code: String): Boolean = update(id) { task ->
        if (!legal(mState(task.state), TaskMachine.Event.PAUSE, TaskMachine.State.PAUSED) || task.lease != workId) return@update task to false
        task.copy(state = State.PAUSED, lease = null,
            errorCode = code.take(80)) to true
    } ?: false

    /** Global Stop is a pause, not deletion. An obsolete worker cannot pause somebody else's step. */
    fun pauseForOwnerStop(id: String, workId: String, expectedStepId: String?): Boolean = update(id) { task ->
        if ((task.state != State.QUEUED && (task.state != State.RUNNING || task.lease != workId)) ||
            (expectedStepId != null && task.steps.getOrNull(task.next)?.id != expectedStepId))
            return@update task to false
        task.copy(state = State.PAUSED, lease = null, errorCode = "STOPPED_BY_OWNER") to true
    } ?: false

    fun resume(id: String): Boolean = update(id) { task ->
        if (!legal(mState(task.state), TaskMachine.Event.RESUME, TaskMachine.State.QUEUED)) return@update task to false
        task.copy(state = State.QUEUED, lease = null, errorCode = null) to true
    } ?: false

    /** Called only after Scheduler.isActive reports no active unique WorkManager work. */
    fun reclaimDeadLease(id: String, expectedLease: String?): Boolean = update(id) { task ->
        if (!legal(mState(task.state), TaskMachine.Event.LEASE_LOST, TaskMachine.State.QUEUED) || task.lease != expectedLease)
            return@update task to false
        task.copy(state = State.QUEUED, lease = null, errorCode = null) to true
    } ?: false

    fun cancel(id: String): Boolean = update(id) { task ->
        if (!legal(mState(task.state), TaskMachine.Event.CANCEL, TaskMachine.State.CANCELLED)) return@update task to false
        task.copy(state = State.CANCELLED, lease = null) to true
    } ?: false

    fun delete(id: String): Boolean = synchronized(lock) {
        val before = load()
        val after = before.filterNot { it.id == id }
        if (before.size == after.size) false else { save(after); true }
    }

    private fun <T> update(id: String, modify: (Task) -> Pair<Task, T>): T? = synchronized(lock) {
        val tasks = load().toMutableList()
        val index = tasks.indexOfFirst { it.id == id }
        if (index < 0) return@synchronized null
        val (changed, value) = modify(tasks[index])
        if (changed != tasks[index]) { tasks[index] = changed; save(tasks) }
        value
    }

    private fun load(): List<Task> {
        if (!file.exists()) return emptyList()
        // Sealed like memory (his instructions and answers); an older plain file is read and sealed on the next save.
        return try { parse(org.ecangi.agent.iaaa.deepmemory.SecureJson.decode(file.readBytes())) } catch (d: org.ecangi.agent.iaaa.deepmemory.SecureJson.Damaged) { throw d }   // key unavailable: kept, never "empty"
        catch (e: Exception) {
            // A damaged tasks file must not crash the tasks panel on every launch.
            StorageRecovery.moveAside(file, "The background tasks file")
            emptyList()
        }
    }

    private fun parse(text: String): List<Task> {
        val json = JSONArray(text)
        return (0 until json.length()).map { i ->
            val obj = json.getJSONObject(i)
            val rows = obj.getJSONArray("steps")
            val steps = (0 until rows.length()).map { j ->
                val row = rows.getJSONObject(j)
                val citations = row.optJSONArray("citations") ?: JSONArray()
                Step(row.getString("id"), row.getString("instruction"),
                    StepState.valueOf(row.getString("state")),
                    (0 until citations.length()).map { k ->
                        val item = citations.getJSONObject(k)
                        Citation(item.getString("text"), item.getString("quote"),
                            item.getString("sourceId"))
                    }, row.optInt("discarded", 0),
                    if (row.has("completedAt") && !row.isNull("completedAt"))
                        row.getLong("completedAt") else null)
            }
            Task(obj.getString("id"), State.valueOf(obj.getString("state")), steps,
                obj.getInt("next"), obj.optString("lease").takeIf { !obj.isNull("lease") },
                obj.optString("errorCode").takeIf { !obj.isNull("errorCode") })
        }
    }

    private fun save(tasks: List<Task>) {
        check(folder.isDirectory) { "App-private filesDir is unavailable" }
        val json = JSONArray()
        tasks.forEach { task ->
            json.put(JSONObject().put("id", task.id).put("state", task.state.name)
                .put("next", task.next).put("lease", task.lease)
                .put("errorCode", task.errorCode)
                .put("steps", JSONArray().also { rows ->
                    task.steps.forEach { step ->
                        rows.put(JSONObject().put("id", step.id)
                            .put("instruction", step.instruction).put("state", step.state.name)
                            .put("discarded", step.discarded)
                            .put("completedAt", step.completedAt)
                            .put("citations", JSONArray().also { verified ->
                                step.citations.forEach { sentence ->
                                    verified.put(JSONObject().put("text", sentence.text)
                                        .put("quote", sentence.quote)
                                        .put("sourceId", sentence.sourceId))
                                }
                            }))
                    }
                }))
        }
        val temp = File.createTempFile("background-tasks-", ".tmp", folder)
        try {
            FileOutputStream(temp).use { out ->
                out.write(org.ecangi.agent.iaaa.deepmemory.SecureJson.encode(json.toString()))   // fails closed without the key: nothing written
                out.fd.sync()
            }
            Files.move(temp.toPath(), file.toPath(),
                StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally { temp.delete() }
    }
}
