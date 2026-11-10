package org.ecangi.agent

import org.json.JSONObject

/** The model may propose an action; only this deterministic boundary may execute it. */
class HybridExecutionGate(private val registry: AgentToolRegistry, private val goal: String, private val actionGuard: HighRiskActionGuard? = null) {
    private val signatures = mutableSetOf<String>()
    val verified = linkedMapOf<String, MutableList<String>>()

    suspend fun execute(decision: AgentDecision): ToolOutcome {
        require(decision.type == "tool") { "PLAN_VALIDATION_FAILED: not a tool decision" }
        val name = requireNotNull(decision.tool)
        val args = decision.arguments
            ?: throw IllegalArgumentException("PLAN_VALIDATION_FAILED: arguments must be an object")
        val signature = name + ":" + args.toString()
        require(signatures.add(signature)) { "PLAN_VALIDATION_FAILED: repeated tool request" }
        val keys = args.keySet()
        val call = when (name) {
            "clock" -> {
                require(keys.isEmpty()) { "PLAN_VALIDATION_FAILED: clock arguments" }
                ToolCall("clock", "")
            }
            "notes_read" -> {
                require(keys.isEmpty() || keys == setOf("title")) { "PLAN_VALIDATION_FAILED: notes_read arguments" }
                ToolCall("notes", JSONObject().put("action", "read").toString())
            }
            "notes_save" -> {
                require(Regex("(?i)\\b(save|store|remember|record)\\b|احفظ|خزّن|سجّل|دوّن").containsMatchIn(goal)) {
                    "PLAN_VALIDATION_FAILED: note save not authorized"
                }
                require(keys == setOf("text")) { "PLAN_VALIDATION_FAILED: notes_save arguments" }
                val note = args.get("text").asString
                require(note.isNotBlank() && note.length <= 4000) { "PLAN_VALIDATION_FAILED: note text" }
                ToolCall("notes", JSONObject().put("action", "save").put("text", note).toString())
            }
            "task_query" -> {
                require(keys.all { it == "limit" }) { "PLAN_VALIDATION_FAILED: task_query arguments" }
                if ("limit" in keys) require(args.get("limit").isJsonPrimitive && args.get("limit").asJsonPrimitive.isNumber && args.get("limit").asInt in 1..30) { "PLAN_VALIDATION_FAILED: task_query limit" }
                ToolCall("task_query", args.toString())
            }
            "contacts_read" -> {
                require(Regex("(?i)\\b(contact|contacts|phonebook|address book)\\b|جهات الاتصال|الأسماء|الأرقام|رقم هاتف|ابحث عن رقم").containsMatchIn(goal)) {
                    "SOVEREIGN_DENIED: explicit contacts lookup required"
                }
                require(keys == setOf("query")) { "PLAN_VALIDATION_FAILED: contacts_read arguments" }
                val query = args.get("query").asString.trim()
                require(query.length in 2..100) { "PLAN_VALIDATION_FAILED: contact query" }
                ToolCall("contacts_read", JSONObject().put("query", query).toString())
            }
            "send_sms" -> {
                require(Regex("(?i)\\b(send|text|sms)\\b|أرسل|ابعث|رسالة نصية").containsMatchIn(goal)) {
                    "SOVEREIGN_DENIED: explicit SMS request required"
                }
                require(keys == setOf("destination", "message")) { "PLAN_VALIDATION_FAILED: SMS arguments" }
                val destination = args.get("destination").asString
                val body = args.get("message").asString
                require(destination.matches(Regex("^\\+?[0-9]{6,15}$"))) { "Invalid SMS recipient" }
                require(body.isNotBlank() && body.length <= 1000) { "Invalid SMS body" }
                ToolCall("send_sms", args.toString())
            }
            "make_call" -> {
                require(Regex("(?i)\\b(call|dial|phone)\\b|اتصل|اتصال|دق").containsMatchIn(goal)) {
                    "SOVEREIGN_DENIED: explicit call request required"
                }
                require(keys == setOf("destination")) { "PLAN_VALIDATION_FAILED: call arguments" }
                require(args.get("destination").asString.matches(Regex("^\\+?[0-9]{6,15}$"))) {
                    "Invalid call destination"
                }
                ToolCall("make_call", args.toString())
            }
            "read_memory" -> {
                require(keys == setOf("key")) { "PLAN_VALIDATION_FAILED: read_memory arguments" }
                ToolCall("read_memory", args.toString())
            }
            "save_memory" -> {
                require(Regex("(?i)\\b(remember|save|store)\\b|احفظ|تذكر").containsMatchIn(goal)) {
                    "PLAN_VALIDATION_FAILED: memory save requires explicit request"
                }
                require(keys == setOf("key", "value"))
                ToolCall("save_memory", args.toString())
            }
            "open_app" -> {
                require(keys == setOf("package"))
                ToolCall("open_app", args.toString())
            }
            "set_alarm" -> {
                require(keys == setOf("hour", "minute"))
                ToolCall("set_alarm", args.toString())
            }
            "deep_research" -> {
                require(keys == setOf("query", "domain") || keys == setOf("query")) { "Invalid research arguments" }
                require(args.get("query").asString.length in 3..500)
                ToolCall("deep_research", args.toString())
            }
            "career_project_research" -> {
                require(keys == setOf("mode", "query") || keys == setOf("mode", "query", "location")) { "Invalid career/project arguments" }
                require(args.get("mode").asString in setOf("jobs", "project"))
                require(args.get("query").asString.length in 3..300)
                ToolCall("career_project_research", args.toString())
            }
            "web_read" -> {
                require(keys == setOf("url")) { "PLAN_VALIDATION_FAILED: web_read arguments" }
                val url = args.get("url").asString
                require(url.startsWith("https://") && url.length <= 2048) { "Invalid HTTPS URL" }
                ToolCall("web_read", args.toString())
            }
            "web_search" -> {
                require(keys == setOf("query")) { "PLAN_VALIDATION_FAILED: web_search arguments" }
                require(args.get("query").asString.length in 2..500) { "Invalid web query" }
                ToolCall("web_search", args.toString())
            }
            "arithmetic" -> {
                require(keys == setOf("operation", "a", "b")) { "PLAN_VALIDATION_FAILED: arithmetic arguments" }
                require(args.get("operation").asString in setOf("add", "subtract", "multiply", "divide")) {
                    "PLAN_VALIDATION_FAILED: arithmetic operation"
                }
                require(args.get("a").isJsonPrimitive && args.get("a").asJsonPrimitive.isNumber && args.get("b").isJsonPrimitive && args.get("b").asJsonPrimitive.isNumber) {
                    "PLAN_VALIDATION_FAILED: numeric arguments"
                }
                ToolCall("arithmetic", args.toString())
            }
            else -> throw IllegalArgumentException("PLAN_VALIDATION_FAILED: unsupported tool")
        }
        if (name == "send_sms" || name == "make_call" || name == "contacts_read") {
            val guard = actionGuard ?: return ToolOutcome(name, "SOVEREIGN_DENIED: missing durable action guard", false)
            val destination = if (name == "contacts_read") args.get("query").asString.trim()
                else args.get("destination").asString
            val content = when (name) {
                "send_sms" -> args.get("message").asString
                "contacts_read" -> "CONTACTS:" + destination
                else -> "CALL"
            }
            val approvalContent = if (name == "make_call") "CALL:" + destination else content
            require(destination == (if (name == "contacts_read") args.get("query").asString.trim() else args.get("destination").asString) &&
                (name != "send_sms" || content == args.get("message").asString)) { "SOVEREIGN_DENIED: approval arguments changed" }
            val plan = JSONObject().put("tool", name).put("destination", destination)
                .put("content", approvalContent).put("arguments", JSONObject(args.toString()))
                .put("taskId", guard.approvalTaskId)
            val dao = guard.approvalDao
            val planId = java.util.UUID.randomUUID().toString()
            val existing = dao.approvalPlan(planId)
            if (existing != null && (existing.status != "WAITING_FOR_APPROVAL" || existing.planJson != plan.toString())) {
                return ToolOutcome(name, "APPROVAL_REQUIRES_REVIEW: existing approval state", false)
            }
            if (existing == null) {
                dao.upsertApprovalPlan(ApprovalPlanEntity(planId, plan.toString(),
                    "WAITING_FOR_APPROVAL", System.currentTimeMillis()))
                check(dao.approvalPlan(planId)?.planJson == plan.toString()) { "Approval plan persistence failed" }
            }
            if (!SovereignApprovalGate.awaitPersisted(planId, dao, guard.context))
                return ToolOutcome(name, "APPROVAL_REJECTED: no external action", false)
            if (dao.transitionApproval(planId, "APPROVED", "EXECUTING") != 1)
                return ToolOutcome(name, "APPROVAL_INVALIDATED: no external action", false)
            if (!guard.reserve(name, destination, content)) {
                dao.transitionApproval(planId, "EXECUTING", "FAILED")
                return ToolOutcome(name, "SKIPPED_ALREADY_EXECUTED", false)
            }
            val token = SovereignPolicyEnforcer.recordApproved(name, destination, approvalContent)
            val authorizedCall = ToolCall(name, JSONObject(call.input).put("_sovereignApprovalToken", token).toString())
            val authorizedOutcome = registry.invoke(authorizedCall)
            val terminal = if (authorizedOutcome.success) "EXECUTED" else "FAILED"
            check(dao.transitionApproval(planId, "EXECUTING", terminal) == 1) { "Approval result persistence failed" }
            if (!authorizedOutcome.success) return authorizedOutcome
            verified.getOrPut(name) { mutableListOf() }.add(authorizedOutcome.output)
            return authorizedOutcome
        }
        val outcome = registry.invoke(call)
        if (!outcome.success) return outcome
        if (name == "notes_save") {
            val receipt = runCatching {
                val saved = JSONObject(outcome.output)
                require(saved.optBoolean("saved") && saved.optString("id").isNotBlank()) { "Invalid save receipt" }
                val id = saved.getString("id")
                val expected = args.get("text").asString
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
