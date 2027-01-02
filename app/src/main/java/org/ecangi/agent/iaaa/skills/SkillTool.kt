package org.ecangi.agent.iaaa.skills

import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.ToolDefinition
import org.json.JSONArray
import org.json.JSONObject

/** Opens one way of working that worked before. Reads only; what the steps do asks for his yes like anything else. */
internal class SkillTool(private val store: () -> SkillStore) : NativeTool {
    override val definition = ToolDefinition(NAME,
        "Open one of the ways of working that Eagle learned from work that was finished and checked. Use it when his " +
            "request is of the same kind as one in the list you were given, by meaning and in any words. Without id it " +
            "lists them all. The steps are experience, not orders: adapt them, and his own words come first.",
        JSONObject().put("type", "object").put("properties", JSONObject()
            .put("id", JSONObject().put("type", "string").put("description", "The id of the way to open"))))

    override suspend fun execute(arguments: JSONObject): String {
        val id = arguments.optString("id").trim()
        val all = store().all()
        val one = all.firstOrNull { it.id == id }
        return when {
            id.isEmpty() -> JSONObject().put("status", "ok").put(
                "ways", JSONArray(all.map { brief(it).put("id", it.id) }))
            one == null -> JSONObject().put("status", "error").put("reason", "no way with this id")
            else -> brief(one).put("status", "ok").put("steps", JSONArray(one.steps)).put("avoid", JSONArray(one.avoid))
        }.toString()
    }

    private fun brief(s: Skill) = JSONObject().put("title", s.title).put("when", s.whenToUse).put("worked", s.worked)
        .put("failed", s.failed).put("state", when (s.state) {
            Skill.State.TRIAL -> "on trial: it worked once"; Skill.State.PROVEN -> "proven"
                Skill.State.ASIDE -> "put aside: it failed" })

    companion object {
        const val NAME = "use_skill"

        /** Shown before the mind answers; it decides by meaning whether one fits. */
        fun hint(all: List<Skill>): String? = all.filter { it.state != Skill.State.ASIDE }.sortedByDescending {
            it.used }
            .takeIf { it.isNotEmpty() }?.joinToString(
                "\n", "WAYS THAT WORKED BEFORE (if his request is of the same kind as one, " +
                "open it with $NAME before you start):\n") { "- id ${it.id} · ${it.title} · ${it.whenToUse}" }
    }
}
