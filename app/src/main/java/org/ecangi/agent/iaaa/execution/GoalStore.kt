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
    enum class Status { ACTIVE, DONE, OVERDUE, STOPPED }
    data class Goal(val id: String, val text: String, val criteria: String = "", val status: Status = Status.ACTIVE,
                    val version: Int = 1, val reasons: List<String> = emptyList(), val deadline: Long? = null,
                    val budgetSteps: Int = 0, val created: Long = 0, val updated: Long = 0)

    companion object {
        private val LOCK = Any()
        const val MAX_GOALS = 40

        /** Pure: the goal's status from its tasks (current plan version only) and the clock. */
        fun status(goal: Goal, tasks: List<ExecutionStore.Task>, now: Long): Status {
            val mine = tasks.filter { it.goalId == goal.id && it.planVersion == goal.version }
            if (goal.status == Status.STOPPED || mine.isEmpty()) return goal.status
            if (mine.all { it.state == State.COMPLETED }) return Status.DONE
            if (mine.all { it.state.terminal }) return Status.STOPPED
            if (goal.deadline != null && now > goal.deadline) return Status.OVERDUE
            return Status.ACTIVE
        }
    }

    fun all(): List<Goal> = synchronized(LOCK) { read() }
    fun get(id: String) = all().firstOrNull { it.id == id }

    fun save(goal: Goal): Goal = synchronized(LOCK) {
        val g = goal.copy(updated = now(), created = goal.created.takeIf { it > 0 } ?: now())
        val rest = read().filterNot { it.id == g.id }
        val kept = rest.filter { it.status == Status.ACTIVE || it.status == Status.OVERDUE } +
            rest.filterNot { it.status == Status.ACTIVE || it.status == Status.OVERDUE }.takeLast(MAX_GOALS)
        write(kept + g); g
    }

    private fun read(): List<Goal> {
        var out = emptyList<Goal>()
        SecureJson.read(file) { text -> val a = JSONArray(text); out = (0 until a.length()).map { decode(a.getJSONObject(it)) } }
        return out
    }

    private fun write(list: List<Goal>) = SecureJson.write(file, JSONArray().apply { list.forEach { g -> put(JSONObject()
        .put("id", g.id).put("text", g.text).put("criteria", g.criteria).put("status", g.status.name).put("version", g.version)
        .put("reasons", JSONArray(g.reasons)).put("deadline", g.deadline).put("budget", g.budgetSteps)
        .put("created", g.created).put("updated", g.updated)) } }.toString())

    private fun decode(o: JSONObject) = Goal(o.getString("id"), o.getString("text"), o.optString("criteria"),
        runCatching { Status.valueOf(o.getString("status")) }.getOrDefault(Status.ACTIVE), o.optInt("version", 1),
        (o.optJSONArray("reasons") ?: JSONArray()).let { r -> (0 until r.length()).map { r.getString(it) } },
        if (o.has("deadline") && !o.isNull("deadline")) o.getLong("deadline") else null, o.optInt("budget"),
        o.optLong("created"), o.optLong("updated"))
}
