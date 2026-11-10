package org.ecangi.agent

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.Instant

enum class StepAction { CLOCK_READ, NOTE_SAVE, NOTE_READ, RESPOND }
enum class StepStatus { PENDING, SUCCEEDED, FAILED, SKIPPED }

data class ExecutionStep(val id: Int, val action: StepAction, val arguments: JSONObject)
data class StepRecord(val id: Int, val action: StepAction, val status: StepStatus, val detail: String)
data class ToolCall(val name: String, val input: String)
data class ToolOutcome(val name: String, val output: String, val success: Boolean)

interface LocalAgentTool {
    val name: String
    val description: String
    val isPaid: Boolean get() = false
    suspend fun run(input: String): String
}

class ClockTool : LocalAgentTool {
    override val name = "clock"
    override val description = "Read current UTC date and time"
    override suspend fun run(input: String): String = Instant.now().toString()
}

class LocalNotesTool(context: Context) : LocalAgentTool {
    override val name = "notes"
    override val description = "Save and read notes in Room"
    private val dao: SovereignDao
    init { dao = SovereignDatabase.get(context).dao() }
    override suspend fun run(input: String): String {
        val args = JSONObject(input)
        return when (args.getString("action")) {
            "save" -> {
                val value = args.getString("text")
                require(value.isNotBlank() && value.length <= 4000)
                check(dao.noteCount() < 200)
                val id = java.util.UUID.randomUUID().toString()
                dao.insertNote(NoteEntity(id, Instant.now().toString(), value))
                check(dao.allNotes().any { it.id == id && it.text == value })
                JSONObject().put("id", id).put("saved", true).toString()
            }
            "read" -> JSONArray().also { result ->
                dao.allNotes().forEach { result.put(JSONObject().put("id", it.id).put("createdAt", it.createdAt).put("text", it.text)) }
            }.toString()
            else -> error("Unsupported notes action")
        }
    }
}

class AgentToolRegistry(tools: List<LocalAgentTool>) {
    private val available: Map<String, LocalAgentTool>
    init {
        require(tools.map { it.name }.toSet().size == tools.size) { "Duplicate tool registration" }
        val supported = setOf("clock", "notes", "task_query", "arithmetic", "save_memory",
            "read_memory", "open_app", "set_alarm", "web_search", "web_read",
            "deep_research", "career_project_research", "send_sms", "make_call", "contacts_read")
        require(tools.all { it.name in supported }) { "Tool registered without HybridExecutionGate route" }
        available = tools.associateBy { it.name }
    }
    fun descriptions(): String = available.values.joinToString("\n") { "${it.name}: ${it.description}" }
    suspend fun invoke(call: ToolCall): ToolOutcome {
        val tool = available[call.name] ?: return ToolOutcome(call.name, "Unknown tool", false)
        if (tool.isPaid) return ToolOutcome(call.name, "REQUIRES_APPROVAL: paid tool execution blocked", false)
        return runCatching { SovereignPolicyEnforcer.checkRegisteredTool(tool); tool.run(call.input) }.fold(
            { ToolOutcome(call.name, it, true) },
            { ToolOutcome(call.name, "${if (it.message?.startsWith("SOVEREIGN_DENIED:") == true) "SOVEREIGN_DENIED" else "TOOL_FAILED"}: ${it.javaClass.simpleName}", false) }
        )
    }
}

class DeterministicDispatcher(private val tools: AgentToolRegistry) {
    suspend fun execute(step: ExecutionStep): StepRecord {
        return try {
            val detail = when (step.action) {
                StepAction.CLOCK_READ -> requireSuccess(tools.invoke(ToolCall("clock", "")))
                StepAction.NOTE_READ -> requireSuccess(tools.invoke(ToolCall("notes", JSONObject().put("action", "read").toString())))
                StepAction.NOTE_SAVE -> {
                    val text = step.arguments.getString("text")
                    require(text.isNotBlank() && text.length <= 4000) { "Invalid note text" }
                    val saved = JSONObject(requireSuccess(tools.invoke(ToolCall("notes",
                        JSONObject().put("action", "save").put("text", text).toString()))))
                    val id = saved.getString("id")
                    val read = JSONArray(requireSuccess(tools.invoke(ToolCall("notes",
                        JSONObject().put("action", "read").toString()))))
                    val matches = (0 until read.length()).count {
                        val note = read.getJSONObject(it)
                        note.optString("id") == id && note.optString("text") == text
                    }
                    check(matches == 1) { "Read-after-write verification failed for note id=$id" }
                    "Saved and verified note id=$id; exact text match=true"
                }
                StepAction.RESPOND -> "Response-only step; no local side effect"
            }
            StepRecord(step.id, step.action, StepStatus.SUCCEEDED, detail.take(12000))
        } catch (e: Exception) {
            StepRecord(step.id, step.action, StepStatus.FAILED,
                "${e.javaClass.simpleName}: ${e.message ?: "Unknown execution error"}")
        }
    }
    private fun requireSuccess(outcome: ToolOutcome): String {
        check(outcome.success) { "${outcome.name}: ${outcome.output}" }
        return outcome.output
    }
}
