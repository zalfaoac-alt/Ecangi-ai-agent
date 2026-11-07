package org.ecangi.agent

import org.json.JSONObject

/** The model may propose an action; only this deterministic boundary may execute it. */
class HybridExecutionGate(private val registry: AgentToolRegistry, private val goal: String, private val noteSaveApproved: Boolean = false, private val reminderApproved: Boolean = false) {
    private val signatures = mutableSetOf<String>()
    val verified = linkedMapOf<String, MutableList<String>>()

    fun execute(decision: JSONObject): ToolOutcome {
        require(decision.optString("type") == "tool") { "PLAN_VALIDATION_FAILED: not a tool decision" }
        val name = decision.getString("tool")
        val args = decision.optJSONObject("arguments")
            ?: throw IllegalArgumentException("PLAN_VALIDATION_FAILED: arguments must be an object")
        val signature = name + ":" + args.toString()
        require(signatures.add(signature)) { "PLAN_VALIDATION_FAILED: repeated tool request" }
        val keys = args.keys().asSequence().toSet()
        val call = when (name) {
            "web_search" -> {
                require(keys == setOf("query")) { "PLAN_VALIDATION_FAILED: web search arguments" }
                val query = args.getString("query").trim()
                require(query.length in 2..300) { "PLAN_VALIDATION_FAILED: web search query" }
                ToolCall("web_search", JSONObject().put("query", query).toString())
            }
            "contacts_search" -> {
                require(keys == setOf("name"))
                val value = args.getString("name").trim()
                require(value.length in 2..100)
                ToolCall(name, JSONObject().put("name", value).toString())
            }
            "device_status" -> {
                require(keys.isEmpty())
                ToolCall(name, "{}")
            }
            "read_sms_log" -> {
                require(keys.all { it == "limit" })
                val limit = args.optInt("limit", 10)
                require(limit in 1..30)
                ToolCall(name, JSONObject().put("limit", limit).toString())
            }
            "send_sms" -> {
                require(keys == setOf("number", "message"))
                require(args.getString("number").length in 3..30 && args.getString("message").length in 1..1600)
                ToolCall(name, args.toString())
            }
            "make_call" -> {
                require(keys == setOf("number"))
                require(args.getString("number").length in 3..30)
                ToolCall(name, args.toString())
            }
            "clock" -> {
                require(keys.isEmpty()) { "PLAN_VALIDATION_FAILED: clock arguments" }
                ToolCall("clock", "")
            }
            "notes_read" -> {
                require(keys.isEmpty()) { "PLAN_VALIDATION_FAILED: notes_read arguments" }
                ToolCall("notes", JSONObject().put("action", "read").toString())
            }
            "notes_save" -> {
                require(noteSaveApproved || Regex("(?i)\\b(save|store|remember|record)\\b|احفظ|خزّن|سجّل|دوّن").containsMatchIn(goal)) {
                    "PLAN_VALIDATION_FAILED: note save not authorized"
                }
                require(keys == setOf("text")) { "PLAN_VALIDATION_FAILED: notes_save arguments" }
                val note = args.getString("text")
                require(note.isNotBlank() && note.length <= 4000) { "PLAN_VALIDATION_FAILED: note text" }
                ToolCall("notes", JSONObject().put("action", "save").put("text", note).toString())
            }
            "schedule_reminder" -> {
                require(keys == setOf("text", "delay_minutes")) { "PLAN_VALIDATION_FAILED: reminder arguments" }
                val text = args.getString("text").trim()
                val minutes = args.getInt("delay_minutes")
                require(text.length in 1..200 && minutes in 1..10080) { "PLAN_VALIDATION_FAILED: reminder limits" }
                require(reminderApproved || Regex("(?iu)ذكرني|تذكير|remind|reminder|alarm").containsMatchIn(goal)) {
                    "PLAN_VALIDATION_FAILED: reminder not authorized"
                }
                ToolCall("schedule_reminder", JSONObject().put("text", text).put("delay_minutes", minutes).toString())
            }
            "task_query" -> {
                require(keys.all { it == "limit" }) { "PLAN_VALIDATION_FAILED: task_query arguments" }
                if ("limit" in keys) require(args.get("limit") is Int && args.getInt("limit") in 1..30) { "PLAN_VALIDATION_FAILED: task_query limit" }
                ToolCall("task_query", args.toString())
            }
            "arithmetic" -> {
                require(keys == setOf("operation", "a", "b")) { "PLAN_VALIDATION_FAILED: arithmetic arguments" }
                require(args.getString("operation") in setOf("add", "subtract", "multiply", "divide")) {
                    "PLAN_VALIDATION_FAILED: arithmetic operation"
                }
                require(args.get("a") is Number && args.get("b") is Number) {
                    "PLAN_VALIDATION_FAILED: numeric arguments"
                }
                ToolCall("arithmetic", args.toString())
            }
            else -> throw IllegalArgumentException("PLAN_VALIDATION_FAILED: unsupported tool")
        }
        val outcome = registry.invoke(call)
        if (!outcome.success) return outcome
        if (name == "schedule_reminder") {
            val receipt = runCatching { JSONObject(outcome.output) }
            if (receipt.isFailure || receipt.getOrNull()?.optBoolean("scheduled") != true) return ToolOutcome(name, "REMINDER_VERIFICATION_FAILED", false)
        }
        if (name == "notes_save") {
            val receipt = runCatching {
                val saved = JSONObject(outcome.output)
                require(saved.optBoolean("saved") && saved.optString("id").isNotBlank()) { "Invalid save receipt" }
                val id = saved.getString("id")
                val expected = args.getString("text")
                val read = registry.invoke(ToolCall("notes", JSONObject().put("action", "read").toString()))
                check(read.success) { "Read-after-write failed" }
                val notes = org.json.JSONArray(read.output)
                val matches = (0 until notes.length()).count { index ->
                    val note = notes.getJSONObject(index)
                    note.optString("id") == id && note.optString("text") == expected
                }
                check(matches == 1) { "Persisted note does not match receipt" }
                "Saved and verified note id=" + id
            }
            if (receipt.isFailure) return ToolOutcome(name, "NOTE_VERIFICATION_FAILED: " + receipt.exceptionOrNull()?.message, false)
            val checked = ToolOutcome(name, receipt.getOrThrow(), true)
            verified.getOrPut(name) { mutableListOf() }.add(checked.output)
            return checked
        }
        verified.getOrPut(name) { mutableListOf() }.add(outcome.output)
        return outcome
    }
}
