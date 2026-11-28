package org.ecangi.agent.iaaa.execution

import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

/**
 * Stage 4 T7 (goal management): a goal the owner set is broken into tasks that may depend on each other.
 * Every task is checked like a single task (TaskPlanner); links must point to earlier-or-later items of the same plan
 * and may not loop. Nothing here approves anything: each task's actions still wait for his approval, and a new plan
 * for the same goal (replanning after a failure) is a new plan he approves again.
 */
object GoalPlanner {
    const val MAX_TASKS = 8

    data class Item(val goal: String, val steps: List<ExecutionStore.Step>, val priority: Int, val after: List<Int>)
    sealed interface Result {
        data class Ok(val goalId: String, val goal: String, val deadline: Long?, val items: List<Item>) : Result
        data class Rejected(val reasons: List<String>) : Result
    }

    fun check(raw: String, offered: Set<String>, zone: ZoneId = ZoneId.systemDefault()): Result {
        val o = runCatching { JSONObject(raw) }.getOrNull() ?: return Result.Rejected(listOf("The goal plan is not a JSON object."))
        val goal = o.optString("goal").trim()
        val rows = o.optJSONArray("tasks") ?: JSONArray()
        val reasons = mutableListOf<String>()
        if (goal.isBlank()) reasons += "The goal is missing."
        if (rows.length() !in 1..MAX_TASKS) reasons += "A goal has 1 to $MAX_TASKS tasks (got ${rows.length()})."
        val deadline = o.optString("deadline").takeIf { it.isNotBlank() }?.let { d ->
            runCatching { LocalDate.parse(d.take(10)).atTime(23, 59).atZone(zone).toInstant().toEpochMilli() }
                .getOrElse { reasons += "The deadline must be a date like 2026-12-31."; null }
        }
        val items = (0 until minOf(rows.length(), MAX_TASKS)).mapNotNull { i ->
            val t = rows.optJSONObject(i) ?: run { reasons += "Task ${i + 1} is not an object."; return@mapNotNull null }
            val after = (t.optJSONArray("after") ?: JSONArray()).let { a -> (0 until a.length()).map { a.optInt(it, -1) - 1 } }
            if (after.any { it !in 0 until rows.length() || it == i }) reasons += "Task ${i + 1}: \"after\" must list other task numbers of this plan (1 = first)."
            when (val p = TaskPlanner.check(t.toString(), offered)) {
                is TaskPlanner.Result.Rejected -> { reasons += p.reasons.map { "Task ${i + 1}: $it" }; null }
                is TaskPlanner.Result.Ok -> Item(p.goal, p.steps, TaskOrder.priorityOf(t.optString("priority")), after)
            }
        }
        if (reasons.isEmpty() && TaskOrder.hasCycle(items.map { it.after })) reasons += "The tasks wait for each other in a loop."
        val id = o.optString("goal_id").trim().takeIf { it.matches(Regex("[A-Za-z0-9-]{8,40}")) } ?: UUID.randomUUID().toString()
        return if (reasons.isEmpty()) Result.Ok(id, goal.take(500), deadline, items) else Result.Rejected(reasons)
    }

    /** Creation order: an item comes after every item it waits for. */
    fun creationOrder(items: List<Item>): List<Int> {
        val done = mutableListOf<Int>()
        while (done.size < items.size) items.indices.filter { it !in done && items[it].after.all(done::contains) }
            .ifEmpty { error("cycle") }.let { done += it.first() }
        return done
    }
}
