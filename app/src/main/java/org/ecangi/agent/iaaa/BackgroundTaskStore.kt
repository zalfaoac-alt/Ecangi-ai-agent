package org.ecangi.agent.iaaa

import org.ecangi.agent.cleanv2.tr
import org.ecangi.agent.iaaa.research.ResearchTaskCodec
import org.ecangi.agent.iaaa.research.ResearchTaskSpec
import org.ecangi.agent.iaaa.research.ResearchTaskReport
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

/** Checkpoints store each step's written answer with its checked quotes, not fetched page bodies. */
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
    /** [text]: the written answer, as the chat would show it; [verification]: what of it is backed by which page. */
    data class Verified(val citations: List<Citation>, val discarded: Int, val text: String = "",
        val verification: String? = null) {
        init {
            require(citations.isNotEmpty() || text.isNotBlank()) { "unverified_claim" }
            require(discarded >= 0)
        }
    }
    data class Step(
        val id: String,
        val instruction: String,
        val state: StepState = StepState.PENDING,
        val citations: List<Citation> = emptyList(),
        val discarded: Int = 0,
        val completedAt: Long? = null,
        val text: String = "",
        val verification: String? = null,
        /** He wrote it; the others joined on the way. */
        val own: Boolean = true,
        /** His own words for this step, when it was said anew on the way; they are never changed. */
        val asked: String? = null
    ) {
        /** What the work is given: the step as it reads now, and always his own words beside it. */
        val order: String get() = if (asked == null) instruction else
            "$instruction\nHis own words for this step, which decide where the two differ: $asked"
        val answer: String? get() = text.ifBlank { null } ?: citations.takeIf { it.isNotEmpty() }
            ?.joinToString("\n") { it.text }
    }
    data class Task(
        val id: String,
        val state: State,
        val steps: List<Step>,
        val next: Int = 0,
        val lease: String? = null,
        val errorCode: String? = null,
        val research: ResearchTaskSpec? = null,
        val report: ResearchTaskReport? = null
    )

    private val folder = privateFilesDir.canonicalFile
    private val file = File(folder, "background_tasks.json")
    private val stopMark = File(folder, "background_tasks.stopped")
    companion object {
        private val lock = Any()
        /** Stops not yet in a saved list, by folder; it holds even when the mark itself could not be written. */
        private val pendingStops = mutableSetOf<String>()
        fun plan(text: String): List<String> {
            val steps = text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
            require(steps.isNotEmpty()) { tr("اكتب خطوة واحدة على الأقل.") }
            require(steps.all { it.length <= 4000 }) { tr("كل خطوة يجب ألا تتجاوز 4000 حرف") }
            return steps
        }
    }

    fun create(instructions: List<String>): Task = synchronized(lock) {
        require(instructions.isNotEmpty()) { "A task needs a step" }
        require(instructions.all { it.isNotBlank() && it.length <= 4000 })
        val tasks = load().toMutableList()
        val task = Task(UUID.randomUUID().toString(), State.QUEUED,
            instructions.map { Step(UUID.randomUUID().toString(), it) })
        tasks.add(task)
        save(tasks)
        task
    }
    /** The origin is unique. Initialize its sealed journal before publishing the task for scheduling. */
    fun reserveResearch(spec: ResearchTaskSpec, initialize: (String) -> Unit): Pair<Task, Boolean> =
        synchronized(lock) {
        val tasks = load().toMutableList()
        val existing = tasks.filter { it.research?.turnId == spec.turnId }
        require(existing.size <= 1) { "duplicate research origin" }
        existing.singleOrNull()?.let {
            require(it.research == spec) { "research origin changed" }
            return@synchronized it to false
        }
        val task = Task(UUID.randomUUID().toString(), State.QUEUED,
            listOf(Step(UUID.randomUUID().toString(), spec.question)), research = spec)
        initialize(task.id)
        tasks.add(task)
        save(tasks)
        task to true
    }

    /** Workflow completion is separate from the report's assessed goal quality. */
    fun completeResearch(id: String, workerId: String, stepId: String,
                         result: ResearchTaskReport): Boolean = update(id) { task ->
        val step = task.steps.getOrNull(task.next)
        val owns = task.state == State.RUNNING && task.lease == workerId && step?.id == stepId &&
            step.state == StepState.RUNNING
        val validTask = task.research != null && task.report == null && task.steps.size == 1
        if (!owns || !validTask) task to false
        else {
            val completed = checkNotNull(step).copy(state = StepState.COMPLETED, completedAt = nowMillis())
            task.copy(steps = listOf(completed), next = task.steps.size, lease = null,
                errorCode = null, state = State.COMPLETED, report = result) to true
        }
    } ?: false

    fun list(): List<Task> = synchronized(lock) { load() }
    fun get(id: String): Task? = synchronized(lock) { load().firstOrNull { it.id == id } }
    fun resumable(): List<Task> = list().filter {
        it.state == State.PAUSED || it.state == State.QUEUED || it.state == State.RUNNING
    }

    fun begin(id: String, workId: String, expectedStepId: String? = null): Step? = update(id) { task ->
        if (task.state == State.CANCELLED || task.state == State.COMPLETED ||
            task.state == State.PAUSED || task.next !in task.steps.indices ||
            (task.lease != null && task.lease != workId)) return@update task to null
        if (expectedStepId != null && task.steps[task.next].id != expectedStepId)
            return@update task to null
        val steps = task.steps.toMutableList()
        steps[task.next] = steps[task.next].copy(state = StepState.RUNNING)
        task.copy(state = State.RUNNING, steps = steps, lease = workId) to steps[task.next]
    }

    /** Only verified, explicitly delimited sentence fields are durably persisted. */
    fun complete(id: String, workId: String, stepId: String, result: Verified): Boolean =
        update(id) { task ->
            if (task.research != null) return@update task to false
            if (task.state != State.RUNNING || task.lease != workId ||
                task.next !in task.steps.indices || task.steps[task.next].id != stepId ||
                task.steps[task.next].state != StepState.RUNNING) return@update task to false
            val steps = task.steps.toMutableList()
            steps[task.next] = steps[task.next].copy(
                state = StepState.COMPLETED, citations = result.citations,
                discarded = result.discarded, completedAt = nowMillis(), text = result.text, verification =
                    result.verification)
            val next = task.next + 1
            task.copy(steps = steps, next = next, lease = null, errorCode = null,
                state = if (next == steps.size) State.COMPLETED else State.QUEUED) to true
        } ?: false

    /** The steps still to come, said anew after step [after]; each keeps its place and its owner, new ones come last. */
    fun replan(id: String, after: String, instructions: List<String>): Boolean = update(id) { task ->
        val left = task.steps.drop(task.next)
        if (task.research != null || task.state != State.QUEUED || task.steps.getOrNull(task.next - 1)?.id != after ||
            instructions.size < left.size || instructions.any { it.isBlank() }) return@update task to false
        task.copy(steps = task.steps.take(task.next) + instructions.mapIndexed { i, words ->
            left.getOrNull(i)?.let { s -> if (words == s.instruction) s else
                s.copy(instruction = words, asked = (s.asked ?: s.instruction.takeIf { s.own })?.takeIf { it != words }) } ?: Step(UUID.randomUUID().toString(), words, own = false)
        }) to true
    } ?: false

    fun pause(id: String, workId: String, code: String): Boolean = update(id) { task ->
        if (task.state != State.RUNNING || task.lease != workId) return@update task to false
        // The owner's Stop is final, also when the task notices it before the list was told.
        if (code == BackgroundTaskWorker.OWNER_STOPPED || BackgroundTaskStop.isOn()) task.copy(state = State.CANCELLED, lease = null) to true
        else task.copy(state = State.PAUSED, lease = null, errorCode = code.take(80)) to true
    } ?: false

    /** The worker gives its task back: a call was cut, and the same work goes on later from its saved steps. */
    fun requeue(id: String, workId: String): Boolean = update(id) { task ->
        if (task.state != State.RUNNING || task.lease != workId) return@update task to false
        task.copy(state = State.QUEUED, lease = null, errorCode = null) to true
    } ?: false

    /** The owner asked for a stopped research to go on, under the choices he has made since. */
    fun authorizeResearch(id: String, policyToken: String): Boolean = update(id) { task ->
        val spec = task.research
        if (task.state != State.PAUSED || spec == null) return@update task to false
        task.copy(research = spec.copy(policyToken = policyToken)) to true
    } ?: false

    fun resume(id: String): Boolean = update(id) { task ->
        if (task.state != State.PAUSED) return@update task to false
        task.copy(state = State.QUEUED, lease = null, errorCode = null) to true
    } ?: false

    /** Called only after Scheduler.isActive reports no active unique WorkManager work. */
    fun reclaimDeadLease(id: String, expectedLease: String?): Boolean = update(id) { task ->
        if (task.state != State.RUNNING || task.lease != expectedLease)
            return@update task to false
        task.copy(state = State.QUEUED, lease = null, errorCode = null) to true
    } ?: false

    fun cancel(id: String): Boolean = update(id) { task ->
        if (task.state == State.CANCELLED || task.state == State.COMPLETED)
            return@update task to false
        task.copy(state = State.CANCELLED, lease = null) to true
    } ?: false

    /** The owner's Stop: every waiting or running task ends for good; a paused one still waits for his own tap. */
    fun cancelActive(): List<String> = synchronized(lock) {
        endActive()   // first, so that it holds even if the list cannot be read or written now
        val ended = readTasks().filter(::isActive).map { it.id }
        if (ended.isEmpty()) stopSettled() else save(load())
        ended
    }

    /** Records the Stop beside a list that cannot be written now; until a save, every reader sees it as obeyed. */
    fun endActive(): Unit = synchronized(lock) {
        pendingStops += stopMark.path
        runCatching { FileOutputStream(stopMark).use { it.write(1); it.fd.sync() } }
        Unit
    }

    private fun stopSettled() { if (!stopMark.exists() || stopMark.delete()) pendingStops -= stopMark.path }

    private fun isActive(task: Task) = task.state == State.QUEUED || task.state == State.RUNNING

    private fun load(): List<Task> = readTasks().let { tasks ->
        if (stopMark.path !in pendingStops && !stopMark.exists()) tasks
        else tasks.map { if (isActive(it)) it.copy(state = State.CANCELLED, lease = null) else it }
    }

    fun delete(id: String): Boolean = synchronized(lock) {
        val before = load()
        val after = before.filterNot { it.id == id }
        if (before.size == after.size) false else { save(after); true }
    }

    internal fun <T> update(id: String, modify: (Task) -> Pair<Task, T>): T? = synchronized(lock) {
        val tasks = load().toMutableList()
        val index = tasks.indexOfFirst { it.id == id }
        if (index < 0) return@synchronized null
        val (changed, value) = modify(tasks[index])
        if (changed != tasks[index]) { tasks[index] = changed; save(tasks) }
        value
    }

    private fun readTasks(): List<Task> {
        if (!file.exists()) return emptyList()
        // Sealed like memory (his instructions and answers); an older plain file is read and sealed on the next save.
        return try { parse(org.ecangi.agent.iaaa.deepmemory.SecureJson.decode(file.readBytes())) } catch (d: org.ecangi.agent.iaaa.deepmemory.SecureJson.Damaged) { throw d }   // key unavailable: kept, never "empty"
        catch (e: Exception) {
            // A damaged tasks file must not crash the tasks panel on every launch.
            StorageRecovery.keepOrRefuse(file, tr("ملف المهام الخلفية"))
            emptyList()
        }
    }

    private fun parse(text: String): List<Task> {
        val json = JSONArray(text)
        return (0 until json.length()).map { i ->
            val obj = json.getJSONObject(i)
            val steps = BackgroundStepCodec.decode(obj.getJSONArray("steps"))
            Task(obj.getString("id"), State.valueOf(obj.getString("state")), steps,
                obj.getInt("next"), obj.optString("lease").takeIf { !obj.isNull("lease") },
                obj.optString("errorCode").takeIf { !obj.isNull("errorCode") },
                if (obj.isNull("research")) null else ResearchTaskCodec.decode(obj.getJSONObject("research")),
                if (obj.isNull("report")) null else ResearchTaskCodec.report(obj.getJSONObject("report")))
        }
    }

    private fun save(tasks: List<Task>) {
        check(folder.isDirectory) { "App-private filesDir is unavailable" }
        val json = JSONArray()
        tasks.forEach { task ->
            json.put(JSONObject().put("id", task.id).put("state", task.state.name)
                .put("next", task.next).put("lease", task.lease)
                .put("errorCode", task.errorCode)
                .put("research", task.research?.let(ResearchTaskCodec::encode))
                .put("report", task.report?.let(ResearchTaskCodec::encode))
                .put("steps", BackgroundStepCodec.encode(task.steps)))
        }
        val temp = File.createTempFile("background-tasks-", ".tmp", folder)
        try {
            FileOutputStream(temp).use { out ->
                out.write(org.ecangi.agent.iaaa.deepmemory.SecureJson.encode(json.toString()))   // fails closed without the key: nothing written
                out.fd.sync()
            }
            Files.move(temp.toPath(), file.toPath(),
                StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            java.nio.channels.FileChannel.open(folder.toPath(), java.nio.file.StandardOpenOption.READ)
                .use { it.force(true) }
            // Every list saved here came from load(), so the Stop is now part of it.
            stopSettled()
        } finally { temp.delete() }
    }
}
