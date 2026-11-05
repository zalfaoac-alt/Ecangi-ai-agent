package org.ecangi.agent

import org.json.JSONArray
import org.json.JSONObject

/** Bounded reasoning loop: model proposes, local allowlist validates, tools execute, model observes. */
class AgentReasoningLoop(
    private val transport: GroqTransport,
    private val registry: AgentToolRegistry
) {
    fun run(key: String, goal: String, history: List<ChatLine>): AgentResult {
        require(key.isNotBlank() && goal.isNotBlank())
        val log = mutableListOf<String>()
        val turns = JSONArray()
        turns.put(message("system", """
            You are Ignacio, an assistant operating with explicitly limited local tools.
            Decide one next action at a time. Reply ONLY with a JSON object:
            {"type":"tool","tool":"clock|notes_read|notes_save|task_query|arithmetic","arguments":{}}
            OR {"type":"final","answer":"clear user-facing response"}.
            clock arguments: {}. notes_read arguments: {}.
            notes_save arguments: {"text":"exact text"}; only if user explicitly asks to save a note.
            task_query arguments: {"limit":10}.
            arithmetic arguments: {"operation":"add|subtract|multiply|divide","a":1,"b":2}.
            No web, email, device control or external execution tools exist.
            Never claim actions without successful tool observations. Never claim independent
            authority for consequential decisions. Do not repeat a tool call with identical inputs.
            Stop after sufficient evidence; explain unsupported requests.
        """.trimIndent()))
        history.dropLast(if (history.lastOrNull()?.role == "user" && history.lastOrNull()?.content == goal) 1 else 0).takeLast(8).forEach {
            turns.put(message(if (it.role == "assistant") "assistant" else "user", it.content.take(1200)))
        }
        turns.put(message("user", goal))
        val used = mutableSetOf<String>()
        val verifiedTools = mutableSetOf<String>()
        val requiredTools = buildSet {
            if (Regex("(?i)\\b(calculate|compute|multiply|divide)\\b|احسب|اضرب|اقسم").containsMatchIn(goal)) add("arithmetic")
            if (Regex("(?i)\\b(current utc|utc time|current time|timestamp)\\b|الوقت الحالي|التوقيت الحالي").containsMatchIn(goal)) add("clock")
        }
        for (iteration in 1..6) {
            val raw = try { transport.ask(key, turns) }
                catch (e: Exception) { return AgentResult("Reasoning request failed: ${e.message}", log + "status=FAILED transport", false) }
            val decision = try {
                val start = raw.indexOf('{')
                val end = raw.lastIndexOf('}')
                require(start >= 0 && end > start)
                JSONObject(raw.substring(start, end + 1))
            } catch (e: Exception) {
                return AgentResult("Could not validate agent decision.", log + "status=FAILED invalid decision", false)
            }
            if (decision.optString("type") == "final") {
                val answer = decision.optString("answer").trim()
                if (answer.isNotEmpty()) {
                    val claims = listOf(
                        "clock" to Regex("(?i)\\b(utc|timestamp|current time)\\b|الوقت الحالي|التوقيت"),
                        "arithmetic" to Regex("(?i)\\b(calculat(?:ed|ion)|computed|multiplied|divided)\\b|حسبت|حساب"),
                        "notes_save" to Regex("(?i)\\b(saved|stored|recorded)\\b|حفظت|سجلت"),
                        "notes_read" to Regex("(?i)\\b(read notes|retrieved notes)\\b|قرأت الملاحظات"),
                        "task_query" to Regex("(?i)\\b(checked tasks|queried tasks)\\b|فحصت المهام")
                    )
                    val unsupported = claims.filter { (tool, pattern) -> pattern.containsMatchIn(answer) && tool !in verifiedTools }
                    val missingRequired = requiredTools - verifiedTools
                    if (missingRequired.isNotEmpty()) return AgentResult(
                        "Required tools were not executed: ${missingRequired.joinToString()}",
                        log + "status=FAILED required tool missing", false)
                    if (unsupported.isNotEmpty()) return AgentResult(
                        "Cannot verify claimed tool actions: ${unsupported.joinToString { it.first }}",
                        log + "status=FAILED unverified tool claim", false)
                    return AgentResult(answer, log)
                }
                return AgentResult("No valid final answer generated.", log + "status=FAILED empty answer", false)
            }
            if (decision.optString("type") != "tool") {
                return AgentResult("Unsupported agent decision.", log + "status=FAILED invalid type", false)
            }
            val name = decision.optString("tool")
            val args = decision.optJSONObject("arguments") ?: JSONObject()
            val signature = name + ":" + args.toString()
            if (!used.add(signature)) return AgentResult("Stopped repeated tool invocation.", log + "status=FAILED repeated tool", false)
            val outcome = when (name) {
                "clock" -> if (args.length() == 0) registry.invoke(ToolCall("clock", "")) else invalid(name)
                "notes_read" -> if (args.length() == 0) registry.invoke(ToolCall("notes", JSONObject().put("action", "read").toString())) else invalid(name)
                "notes_save" -> {
                    val explicit = Regex("(?i)\\b(save|store|remember|record)\\b|احفظ|خزّن|سجّل|دون").containsMatchIn(goal)
                    val note = args.optString("text")
                    if (!explicit || note.isBlank() || note.length > 4000) invalid(name)
                    else registry.invoke(ToolCall("notes", JSONObject().put("action", "save").put("text", note).toString()))
                }
                "task_query" -> if (args.keys().asSequence().all { it == "limit" }) registry.invoke(ToolCall("task_query", args.toString())) else invalid(name)
                "arithmetic" -> if (listOf("operation", "a", "b").all { args.has(it) } &&
                    args.keys().asSequence().all { it in setOf("operation", "a", "b") })
                    registry.invoke(ToolCall("arithmetic", args.toString())) else invalid(name)
                else -> invalid(name)
            }
            log.add("Step $iteration action=$name status=${if (outcome.success) "SUCCEEDED" else "FAILED"} detail=${outcome.output.take(1000)}")
            if (!outcome.success) return AgentResult("Tool execution failed: ${outcome.output}", log, false)
            verifiedTools.add(name)
            turns.put(message("assistant", decision.toString()))
            turns.put(message("user", "Verified tool observation for $name: ${outcome.output.take(6000)}. Choose next tool or final answer."))
        }
        return AgentResult("Reasoning stopped at the six-step safety limit. Review execution log.", log + "status=FAILED iteration limit", false)
    }

    private fun invalid(name: String) = ToolOutcome(name, "Tool not permitted or invalid arguments", false)
    private fun message(role: String, content: String) =
        JSONObject().put("role", role).put("content", content)
}
