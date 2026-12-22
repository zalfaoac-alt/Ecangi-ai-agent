package org.ecangi.agent.iaaa.orchestra

import org.json.JSONArray
import org.json.JSONObject

/** What the model is shown. Text written by providers travels only in fields named untrusted. */
internal class OrchestraViews(private val experience: ToolExperience) {
    /** Shortened level by level until it fits whole: a cut JSON would be worse than a shorter one. */
    fun result(request: ToolRequest, found: ToolScout.Result): String {
        val fitting = LEVELS.asSequence().map { (options, about) -> render(request, found, options, about) }
        val out = fitting.firstOrNull { it.toString().length <= MAX_CHARS } ?: fitting.last()
        addSchemas(out, found.picks)
        return out.toString()
    }

    private fun render(request: ToolRequest, found: ToolScout.Result, shown: Int, about: Int): JSONObject {
        val steps = JSONArray()
        found.picks.forEachIndexed { i, picks ->
            val step = request.steps[i]
            val row = JSONObject().put("step", i + 1).put("need", step.need).put("status", status(picks))
            if (step.after.isNotEmpty()) row.put("after", JSONArray(step.after))
            // Said before anything runs: a chain that cannot pass its result on is not a plan.
            val unread = picks.firstOrNull()?.option?.readableByModel == false
            if (unread && (i + 1) in request.feeding) row.put("chain_warning", CHAIN)
            steps.put(row.put("options", JSONArray().apply {
                picks.take(shown).forEachIndexed { place, pick -> put(option("${i + 1}.${place + 1}", pick, about)) }
            }))
        }
        val out = JSONObject().put("success", !found.blind).put("steps", steps)
            .put("sources", JSONObject(found.sources)).put("note", NOTE)
        return if (found.blind) out.put("error_code", "SOURCES_UNAVAILABLE") else out
    }

    fun details(ref: String, option: ToolOption): String {
        val out = JSONObject().put("success", true).put("ref", ref).put("tool", option.title).put("call", option.call)
            .put("untrusted_description", option.description)
        val schema = option.schema
        return when {
            schema == null -> out.put("input_schema", JSONObject.NULL)
            schema.toString().length > SCHEMA_CHARS -> out.put("success", false).put("error_code", "SCHEMA_TOO_LARGE")
            else -> out.put("input_schema", schema)
        }.toString()
    }

    private fun status(picks: List<ToolPicker.Pick>): String = when (picks.firstOrNull()?.option?.readiness) {
        null -> "NOTHING_FOUND"
        Readiness.READY -> "FOUND"
        Readiness.OWNER_APPROVES_CALL -> "FOUND_NEEDS_APPROVAL"
        Readiness.NEEDS_CONNECTION -> "CONNECT_FIRST"
        Readiness.LEAD_ONLY -> "UNKNOWN_SERVERS_ONLY"
    }

    private fun option(ref: String, pick: ToolPicker.Pick, about: Int): JSONObject {
        val o = pick.option
        val seen = experience.of(o.key)
        return JSONObject().put("ref", ref).put("tool", o.title.take(TITLE_CHARS))
            .put("source", o.key.substringBefore(':'))
            .put("readiness", o.readiness.name).put("cost", o.cost.name).put("call", o.call)
            .put("track_record", if (seen == null) "never used" else "${seen.good} of ${seen.total} worked")
            .put("result_reaches_you", o.readableByModel)
            .apply { if (about > 0) put("untrusted_description", o.description.take(about)) }
            .apply { if (pick.resting) put("recent_failures", true) }
    }

    /** The best option of each step carries its input schema while there is room; tool_details has the others. */
    private fun addSchemas(out: JSONObject, picks: List<List<ToolPicker.Pick>>) {
        picks.forEachIndexed { i, options ->
            val schema = options.firstOrNull()?.option?.schema ?: return@forEachIndexed
            val room = MAX_CHARS - out.toString().length
            if (schema.toString().length + MARGIN <= room) out.getJSONArray("steps").getJSONObject(i)
                .getJSONArray("options").getJSONObject(0).put("input_schema", schema)
        }
    }

    companion object {
        /** The model is given at most 8,000 characters of a result. */
        const val MAX_CHARS = 7_600
        const val SCHEMA_CHARS = 7_000
        private const val MARGIN = 20
        private const val TITLE_CHARS = 80
        private const val FULL_ABOUT = 110
        private const val SHORT_ABOUT = 40
        /** Options shown per step, and characters of each description. tool_details always has the rest. */
        private val LEVELS = listOf(ToolPicker.SHOWN to FULL_ABOUT, ToolPicker.SHOWN to SHORT_ABOUT, 2 to 0, 1 to 0)
        private const val CHAIN = "The result of this connected app is shown to the owner and does not reach you, so " +
            "a later step cannot use it. Say so, or use another option."
        private const val NOTE = "Proposals only; nothing ran. Use option 1 of each step with its call."
    }
}
