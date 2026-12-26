package org.ecangi.agent.iaaa.execution

import org.ecangi.agent.iaaa.deepmemory.SecureJson
import org.ecangi.agent.iaaa.execution.TaskMachine.State
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Stage 4 T7 (audit T7-007): a goal as its own encrypted record — his words, success criteria, status, plan versions
 * with the reason of each replanning, deadline, and the step budget he approved (the plan's own steps: the worker
 * runs nothing beyond them and retries are capped, so the budget is the plan). Its status follows its tasks.
 */
class GoalStore(private val file: File, private val now: () -> Long = System::currentTimeMillis) {
    /** REVIEW = every task of the plan finished and proven (or confirmed): HE judges whether the goal is achieved (DONE). */
    enum class Status { ACTIVE, REVIEW, DONE, OVERDUE, STOPPED }
    data class Goal(val id: String, val text: String, val criteria: String = "", val status: Status = Status.ACTIVE,
                    val version: Int = 1, val reasons: List<String> = emptyList(), val deadline: Long? = null,
                    val budgetSteps: Int = 0, val created: Long = 0, val updated: Long = 0)

    companion object {
        private val LOCK = Any()
        const val MAX_GOALS = 40

        /** Pure: the goal's status from its tasks (current plan version only) and the clock. */
        fun status(goal: Goal, tasks: List<ExecutionStore.Task>, now: Long): Status {
            val mine = tasks.filter { it.goalId == goal.id && it.planVersion == goal.version }
            if (goal.status == Status.STOPPED || goal.status == Status.DONE || mine.isEmpty()) return goal.status
            // Re-audit R-T7-03: finishing the steps is not achieving the goal; only he says it is DONE.
            if (mine.all { it.state == State.COMPLETED && (StepVerifier.allVerified(it) || it.resultConfirmed) }) return Status.REVIEW
            if (mine.all { it.state.terminal } && mine.any { it.state != State.COMPLETED }) return Status.STOPPED
            if (goal.deadline != null && now > goal.deadline) return Status.OVERDUE
            return Status.ACTIVE
        }
    }

    /**
     * Re-audit R-T7-02: tasks are written first, the goal record second. If the app died between the two, the record
     * is rebuilt from the tasks (missing goal, or a newer plan version than the record knows).
     */
    fun repair(tasks: List<ExecutionStore.Task>): List<Goal> = synchronized(LOCK) {
        val goals = read().associateBy { it.id }
        tasks.filter { it.goalId.isNotBlank() }.groupBy { it.goalId }.mapNotNull { (id, ts) ->
            val v = ts.maxOf { it.planVersion }; val g = goals[id]
            if (g != null && g.version >= v) return@mapNotNull null
            val newest = ts.filter { it.planVersion == v }
            val meta = runCatching { JSONObject(newest.first().goalMetadata) }.getOrNull()
            val reasons = meta?.optJSONArray("reasons")?.let { a -> (0 until a.length()).map { a.getString(it) } } ?: g?.reasons.orEmpty()
            save(Goal(id, meta?.optString("text") ?: g?.text ?: newest.first().goal, meta?.optString("criteria") ?: g?.criteria.orEmpty(), Status.ACTIVE, v,
                reasons + "v$v: rebuilt after an interruption", newest.firstNotNullOfOrNull { it.deadline },
                newest.sumOf { it.steps.size }, meta?.optLong("created") ?: g?.created ?: 0))
        }
    }

    fun all(): List<Goal> = synchronized(LOCK) { read() }
    fun get(id: String) = all().firstOrNull { it.id == id }

    fun save(goal: Goal): Goal = synchronized(LOCK) {
        val existing = get(goal.id)
        if (existing != null && existing.version > goal.version) return@synchronized existing
        val g = goal.copy(updated = now(), created = goal.created.takeIf { it > 0 } ?: now())
        val rest = read().filterNot { it.id == g.id }
        val kept = rest.filter { it.status == Status.ACTIVE || it.status == Status.OVERDUE || it.status == Status.REVIEW } +
            rest.filterNot { it.status == Status.ACTIVE || it.status == Status.OVERDUE || it.status == Status.REVIEW }.takeLast(MAX_GOALS)
        write(kept + g); g
    }

    fun confirm(id: String, version: Int, tasks: List<ExecutionStore.Task>): Boolean = synchronized(LOCK) {
        val g = get(id) ?: return@synchronized false
        if (g.version != version || g.status != Status.REVIEW || tasks.any { it.goalId == id && it.planVersion > version } || status(g, tasks, now()) != Status.REVIEW) return@synchronized false
        save(g.copy(status = Status.DONE)); true
    }

    private fun read(): List<Goal> {
        var out = emptyList<Goal>()
        SecureJson.read(file) { text -> val a = JSONArray(text); out = (0 until a.length()).map { decode(a.getJSONObject(it)) } }
        return out
    }

    private fun write(list: List<Goal>) {
        SecureJson.write(file, JSONArray().apply { list.forEach { g -> put(JSONObject()
        .put("id", g.id).put("text", g.text).put("criteria", g.criteria).put("status", g.status.name).put("version", g.version)
        .put("reasons", JSONArray(g.reasons)).put("deadline", g.deadline).put("budget", g.budgetSteps)
        .put("created", g.created).put("updated", g.updated)) } }.toString())
        org.ecangi.agent.iaaa.notice.NoticeCare.changed()
    }

    private fun decode(o: JSONObject) = Goal(o.getString("id"), o.getString("text"), o.optString("criteria"),
        runCatching { Status.valueOf(o.getString("status")) }.getOrDefault(Status.ACTIVE), o.optInt("version", 1),
        (o.optJSONArray("reasons") ?: JSONArray()).let { r -> (0 until r.length()).map { r.getString(it) } },
        if (o.has("deadline") && !o.isNull("deadline")) o.getLong("deadline") else null, o.optInt("budget"),
        o.optLong("created"), o.optLong("updated"))
}
