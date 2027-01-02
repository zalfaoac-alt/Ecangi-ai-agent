package org.ecangi.agent.iaaa.execution

import org.ecangi.agent.iaaa.ToolInput
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * Part 2 §2 (planning): the model proposes a plan as JSON; the phone checks it before anything is saved. Only tools the
 * app knows and offers are accepted, each step has a title and a check ("how we will know it worked"), arguments must
 * fit the tool's own contract, and the approval level of each step comes from ExecutionPolicy — the model cannot mark a
 * step as harmless. A rejected plan returns the reasons so the model can fix it once.
 */
object TaskPlanner {
    sealed interface Result {
        data class Ok(val goal: String, val steps: List<ExecutionStore.Step>) : Result
        data class Rejected(val reasons: List<String>) : Result
    }

    /**
     * [offered] = the tools available in this session with their contracts (a disabled module's tools are not
     * offered).
     */
    fun check(raw: String, offered: Map<String, JSONObject>): Result {
        val o = runCatching { JSONObject(raw.substring(raw.indexOf('{'), raw.lastIndexOf('}') + 1)) }.getOrNull()
            ?: return Result.Rejected(listOf("The plan is not a JSON object {\"goal\",\"steps\"}."))
        val goal = o.optString("goal").trim()
        val rows = o.optJSONArray("steps") ?: JSONArray()
        val reasons = mutableListOf<String>()
        if (goal.isBlank()) reasons += "The plan has no goal."
        if (rows.length() == 0) reasons += "A plan needs at least one step."
        val steps = (0 until rows.length()).mapNotNull { i ->
            val s = rows.optJSONObject(i) ?: run { reasons += "Step ${i + 1} is not an object."
                return@mapNotNull null }
            val tool = s.optString("tool").trim(); val title = s.optString("title").trim()
            val check = s.optString("check").trim()
            val args = s.opt("args")
            when {
                title.isBlank() -> reasons += "Step ${i + 1} has no title."
                tool !in offered -> reasons += "Step ${i + 1} uses \"$tool\", which is not available here."
                ExecutionPolicy.levelOf(tool) == null ->
                    reasons += "Step ${i + 1} uses \"$tool\", which is not cleared for tasks."
                args != null && args !is JSONObject -> reasons += "Step ${i + 1}: args must be a JSON object."
                check.isBlank() -> reasons += "Step ${i + 1} has no check (how we know it worked)."
                (args?.toString()?.length ?: 0) > 4000 ->
                    reasons += "Step ${i + 1}: args are too long (over 4000 characters); split the step."
                unfit(offered.getValue(tool), args as? JSONObject) != null ->
                    reasons += "Step ${i + 1} ($tool): args do not fit this tool: ${unfit(offered.getValue(tool), args as? JSONObject)}."
                else -> return@mapNotNull ExecutionStore.Step(UUID.randomUUID().toString(), title.take(200), tool,
                    ((args as? JSONObject) ?: JSONObject()).toString(), check.take(300))
            }
            null
        }
        return if (reasons.isEmpty()) Result.Ok(goal.take(500), steps) else Result.Rejected(reasons)
    }

    /** Why [args] cannot run with this tool, found before he approves a plan that could only fail; null = they fit. */
    private fun unfit(contract: JSONObject, args: JSONObject?): String? {
        val given = args ?: JSONObject()
        val fields = contract.optJSONObject("properties")?.keys()?.asSequence()?.toList().orEmpty()
        return ToolInput.violation(contract, given)
            ?: "only ${fields.joinToString()} may be given".takeIf {
                contract.opt("additionalProperties") == false && given.keys().asSequence().any { it !in fields } }
    }

    /** What the model is told when asked for a plan: the tools it may use and the exact shape. */
    fun instructions(offered: Map<String, String>): String = buildString {
        appendLine("Plan this task as steps that each call ONE tool. Return only JSON:")
        appendLine("{\"goal\":\"...\",\"steps\":[{\"title\":\"short, in the owner's " +
            "language\",\"tool\":\"tool_name\",\"args\":{...},\"check\":\"how we will know this step worked\"}]}")
        appendLine("As many steps as the work needs, no more. Use only these tools:")
        offered.filterKeys { ExecutionPolicy.levelOf(it) != null }.forEach {
            (n, d) -> appendLine("- $n: ${d.take(160)}") }
        append("Do not plan steps that send, call, delete or tap unless the owner's own words asked for them; those " +
            "wait for his approval one by one.")
    }
}
