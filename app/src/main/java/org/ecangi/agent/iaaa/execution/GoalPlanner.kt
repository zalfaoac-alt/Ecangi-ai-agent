package org.ecangi.agent.iaaa.execution

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZonedDateTime
import java.time.ZoneId
import java.util.UUID

/**
 * Stage 4 T7 (goal management): a goal the owner set is broken into tasks that may depend on each other.
 * Every task is checked like a single task (TaskPlanner); links must point to earlier-or-later items of the same plan
 * and may not loop. Nothing here approves anything: each task's actions still wait for his approval, and a new plan
 * for the same goal (replanning after a failure) is a new plan he approves again.
 */
object GoalPlanner {
    data class Item(val goal: String, val steps: List<ExecutionStore.Step>, val priority: Int, val after: List<Int>)
    sealed interface Result {
        data class Ok(val goalId: String, val goal: String, val deadline: Long?, val items: List<Item>) : Result
        data class Rejected(val reasons: List<String>) : Result
    }

    fun check(raw: String, offered: Map<String, JSONObject>, zone: ZoneId = ZoneId.systemDefault()): Result {
        val o = runCatching { JSONObject(raw) }.getOrNull() ?:
            return Result.Rejected(listOf("The goal plan is not a JSON object."))
        val goal = o.optString("goal").trim()
        val rows = o.optJSONArray("tasks") ?: JSONArray()
        val reasons = mutableListOf<String>()
        if (goal.isBlank()) reasons += "The goal is missing."
        if (rows.length() == 0) reasons += "A goal needs at least one task."
        val deadline = given(o, "deadline")?.let { d ->
            (d as? String)?.let { moment(it.trim(), zone) }?.toEpochMilli() ?: run { reasons += DEADLINE; null }
        }
        val items = (0 until rows.length()).mapNotNull { i ->
            val t = rows.optJSONObject(i) ?: run { reasons += "Task ${i + 1} is not an object."
                return@mapNotNull null }
            val after = waitsFor(given(t, "after"))
            if (after == null || after.any { it !in 0 until rows.length() || it == i }) reasons += "Task ${i + 1}: \"after\" must list other task numbers of this plan as whole numbers, like [1,2] (1 = first)."
            when (val p = TaskPlanner.check(t.toString(), offered)) {
                is TaskPlanner.Result.Rejected -> { reasons += p.reasons.map { "Task ${i + 1}: $it" }; null }
                is TaskPlanner.Result.Ok -> Item(p.goal, p.steps, TaskOrder.priorityOf(t.optString("priority")),
                    after.orEmpty())
            }
        }
        if (reasons.isEmpty() && TaskOrder.hasCycle(
            items.map { it.after })) reasons += "The tasks wait for each other in a loop."
        val id = o.optString("goal_id").trim().takeIf { it.matches(Regex("[A-Za-z0-9-]{8,40}")) } ?: UUID.randomUUID()
            .toString()
        return if (reasons.isEmpty()) Result.Ok(id, goal.take(500), deadline, items) else Result.Rejected(reasons)
    }

    private const val DEADLINE = "The deadline must be a date like 2026-12-31, with its hour when he gave one: " +
        "2026-12-31T18:00 (his phone's zone) or 2026-12-31T18:00+02:00."

    /** What was written under [name]; null when nothing was. */
    private fun given(o: JSONObject, name: String): Any? = o.opt(name).takeUnless {
        it == null || it == JSONObject.NULL || it == "" }

    /**
     * A day alone ends with the day. An hour or a zone he gave is kept; what cannot be read whole is not a date
     * (null).
     */
    private fun moment(text: String, zone: ZoneId): Instant? {
        val iso = text.replaceFirst(Regex("^(\\d{4}-\\d{2}-\\d{2}) +"), "$1T")
        return sequenceOf<() -> Instant>({ LocalDate.parse(iso).atTime(23, 59).atZone(zone).toInstant() },
            { LocalDateTime.parse(iso).atZone(zone).toInstant() }, { OffsetDateTime.parse(iso).toInstant() },
            { ZonedDateTime.parse(iso).toInstant() }).firstNotNullOfOrNull { runCatching(it).getOrNull() }
    }

    /**
     * The places (0 = first) of the tasks it waits for; null when one is not a whole number: an order is never
     * guessed.
     */
    private fun waitsFor(after: Any?): List<Int>? {
        if (after == null) return emptyList()
        val numbers = (after as? JSONArray)?.let { a -> (0 until a.length()).map { a.opt(it) as? Int } }
        return numbers?.takeIf { null !in it }?.map { it!! - 1 }
    }

    /** Creation order: an item comes after every item it waits for. */
    fun creationOrder(items: List<Item>): List<Int> {
        val done = mutableListOf<Int>()
        while (done.size < items.size) items.indices.filter { it !in done && items[it].after.all(done::contains) }
            .ifEmpty { error("cycle") }.let { done += it.first() }
        return done
    }
}
