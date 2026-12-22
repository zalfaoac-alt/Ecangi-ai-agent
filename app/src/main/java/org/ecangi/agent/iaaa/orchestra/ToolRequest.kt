package org.ecangi.agent.iaaa.orchestra

import org.ecangi.agent.iaaa.governance.OutboundPolicy
import org.json.JSONArray
import org.json.JSONObject

/** One step of the owner's task as the model describes it: what is needed, and which earlier steps feed it. */
internal class ToolStep(val need: String, val topic: String, val after: List<Int>)

/** The checked input of tool_find. The approval card and the search use this same reading, so they cannot differ. */
internal class ToolRequest private constructor(val steps: List<ToolStep>, val onPhoneOnly: Boolean) {
    /** Steps (1-based) whose result a later step has to read. */
    val feeding: Set<Int> = steps.flatMap { it.after }.toSet()

    companion object {
        const val MAX_STEPS = 5
        const val MAX_NEED = 160
        private const val MIN_NEED = 3
        private const val MAX_TOPIC = 40
        private const val ON_PHONE = "on_phone_only"
        private val FIELDS = setOf("steps", ON_PHONE)
        private val STEP_FIELDS = setOf("need", "topic", "after")

        /** null = not a valid request: nothing is searched and nothing leaves the phone. */
        fun parse(arguments: JSONObject): ToolRequest? {
            val flag = arguments.opt(ON_PHONE) ?: false
            val known = flag is Boolean && arguments.keys().asSequence().all { it in FIELDS }
            val rows = (arguments.opt("steps") as? JSONArray)?.takeIf { known && it.length() in 1..MAX_STEPS }
                ?: return null
            val steps = (0 until rows.length()).mapNotNull { i -> (rows.opt(i) as? JSONObject)?.let { step(it, i) } }
            return if (steps.size == rows.length()) ToolRequest(steps, flag == true) else null
        }

        /** Exactly the texts that would leave the phone, one per line; "" when none would. */
        fun outgoing(arguments: JSONObject): String {
            val request = parse(arguments)?.takeIf { !it.onPhoneOnly } ?: return ""
            return request.steps.joinToString("\n") { s ->
                if (s.topic.isEmpty()) s.need else "${s.need} [${s.topic}]"
            }
        }

        private fun step(row: JSONObject, index: Int): ToolStep? {
            val need = english(row.opt("need"), MAX_NEED)?.takeIf { it.length >= MIN_NEED }
            val topic = if (row.has("topic")) english(row.opt("topic"), MAX_TOPIC) else ""
            val after = after(row, index)
            val known = row.keys().asSequence().all { it in STEP_FIELDS }
            val texts = if (known && need != null && topic != null) need to topic else null
            return if (texts != null && after != null) ToolStep(texts.first, texts.second, after) else null
        }

        /** Tool catalogues are searched in English; secrets are masked before anything is compared or sent. */
        private fun english(value: Any?, max: Int): String? {
            val text = (value as? String)?.trim()?.takeIf { it.length <= max && it.all { c -> c in ' '..'~' } }
            return text?.let(OutboundPolicy::forSearch)
        }

        /** Only earlier steps can feed a step, so a plan never waits for itself. */
        private fun after(row: JSONObject, index: Int): List<Int>? {
            val list = if (row.has("after")) row.opt("after") as? JSONArray else JSONArray()
            val numbers = list?.let { l -> (0 until l.length()).map { l.opt(it) as? Int ?: 0 } }
            return numbers?.distinct()?.takeIf { all -> all.all { it in 1..index } }
        }
    }
}
