package org.ecangi.agent.iaaa.execution

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * Part 2 §2 (planning): the model proposes a plan as JSON; the phone checks it before anything is saved.
 * Only tools the app knows and offers are accepted, each step has a title and a check ("how we will know it
 * worked"), arguments must be an object, and the approval level of each step comes from ExecutionPolicy — the
 * model cannot mark a step as harmless. A rejected plan returns the reasons so the model can fix it once.
 */
object TaskPlanner {
    sealed interface Result {
        data class Ok(val goal: String, val steps: List<ExecutionStore.Step>) : Result
        data class Rejected(val reasons: List<String>) : Result
    }

    /** [offered] = names of the tools available in this session (a disabled module's tools are not offered). */
    fun check(raw: String, offered: Set<String>): Result {
        val o = runCatching { JSONObject(raw.substring(raw.indexOf('{'), raw.lastIndexOf('}') + 1)) }.getOrNull()
            ?: return Result.Rejected(listOf("The plan is not a JSON object {\"goal\",\"steps\"}."))
        val goal = o.optString("goal").trim()
        val rows = o.optJSONArray("steps") ?: JSONArray()
        val reasons = mutableListOf<String>()
        if (goal.isBlank()) reasons += "The plan has no goal."
        if (rows.length() !in 1..ExecutionStore.MAX_STEPS) reasons += "A plan has 1 to ${ExecutionStore.MAX_STEPS} steps (got ${rows.length()})."
        val steps = (0 until minOf(rows.length(), ExecutionStore.MAX_STEPS)).mapNotNull { i ->
            val s = rows.optJSONObject(i) ?: run { reasons += "Step ${i + 1} is not an object."; return@mapNotNull null }
            val tool = s.optString("tool").trim(); val title = s.optString("title").trim(); val check = s.optString("check").trim()
            val args = s.opt("args")
            when {
                title.isBlank() -> reasons += "Step ${i + 1} has no title."
                tool !in offered -> reasons += "Step ${i + 1} uses \"$tool\", which is not available here."
                ExecutionPolicy.levelOf(tool) == null -> reasons += "Step ${i + 1} uses \"$tool\", which is not cleared for tasks."
                args != null && args !is JSONObject -> reasons += "Step ${i + 1}: args must be a JSON object."
                check.isBlank() -> reasons += "Step ${i + 1} has no check (how we know it worked)."
                (args?.toString()?.length ?: 0) > 4000 -> reasons += "Step ${i + 1}: args are too long (over 4000 characters); split the step."
                else -> return@mapNotNull ExecutionStore.Step(UUID.randomUUID().toString(), title.take(200), tool,
                    ((args as? JSONObject) ?: JSONObject()).toString(), check.take(300))
            }
            null
        }
        return if (reasons.isEmpty()) Result.Ok(goal.take(500), steps) else Result.Rejected(reasons)
    }

    /** What the model is told when asked for a plan: the tools it may use and the exact shape. */
    fun instructions(offered: Map<String, String>): String = buildString {
        appendLine("Plan this task as steps that each call ONE tool. Return only JSON:")
        appendLine("{\"goal\":\"...\",\"steps\":[{\"title\":\"short, in the owner's language\",\"tool\":\"tool_name\",\"args\":{...},\"check\":\"how we will know this step worked\"}]}")
        appendLine("At most ${ExecutionStore.MAX_STEPS} steps. Use only these tools:")
        offered.filterKeys { ExecutionPolicy.levelOf(it) != null }.forEach { (n, d) -> appendLine("- $n: ${d.take(160)}") }
        appendLine("Use automatic checks only when they express the actual requirement: arithmetic_result or arithmetic.result=<number>, results found for web search, or file saved for text files. Keep any stricter requirement in check unchanged; unsupported checks require owner review and must not be weakened to gain verification.")
        append("Do not plan steps that send, call, delete or tap unless the owner's own words asked for them; those wait for his approval one by one.")
    }
}
