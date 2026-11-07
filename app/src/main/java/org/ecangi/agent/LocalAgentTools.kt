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
    val riskLevel: ToolRiskLevel get() = ToolRiskLevel.SAFE
    fun run(input: String): String
}

class ClockTool : LocalAgentTool {
    override val name = "clock"
    override val description = "Read current UTC date and time"
    override fun run(input: String): String = Instant.now().toString()
}

class LocalNotesTool(private val context: Context) : LocalAgentTool {
    override val name = "notes"
    override val description = "Save or read notes in private app storage"
    private val file: File get() = File(context.filesDir, "ignacio-agent-notes.json")
    override fun run(input: String): String {
        val args = JSONObject(input)
        return when (args.getString("action")) {
            "save" -> {
                val text = args.getString("text")
                require(text.isNotBlank() && text.length <= 4000) { "Note must be 1-4000 characters" }
                val notes = readNotes()
                require(notes.length() < 200) { "Notes capacity reached" }
                val id = java.util.UUID.randomUUID().toString()
                notes.put(JSONObject().put("id", id).put("createdAt", Instant.now().toString()).put("text", text))
                val temp = File(context.filesDir, "ignacio-agent-notes.tmp")
                temp.writeText(notes.toString(), Charsets.UTF_8)
                check(temp.renameTo(file)) { "Unable to atomically replace notes file" }
                UnifiedStateMachine.requireVerifiedWrite(notes.toString(), readNotes().toString(), "notes")
                JSONObject().put("id", id).put("saved", true).toString()
            }
            "read" -> readNotes().toString()
            else -> error("Unsupported notes action: ${args.getString("action")}")
        }
    }
    private fun readNotes(): JSONArray =
        if (file.exists()) JSONArray(file.readText(Charsets.UTF_8)) else JSONArray()
}

class AgentToolRegistry(tools: List<LocalAgentTool>, private val approval: ((String, String) -> Boolean)? = null) {
    private val available = tools.associateBy { it.name }
    fun descriptions(): String = available.values.joinToString("\n") { "${it.name}: ${it.description}" }
    fun invoke(call: ToolCall): ToolOutcome {
        val tool = available[call.name] ?: return ToolOutcome(call.name, "Unknown tool", false)
        if (tool.riskLevel == ToolRiskLevel.HIGH_RISK && approval?.invoke(tool.name, call.input) != true) {
            return ToolOutcome(call.name, "DENIED: explicit user approval was not granted", false)
        }
        return runCatching { tool.run(call.input) }.fold(
            { ToolOutcome(call.name, it, true) },
            { ToolOutcome(call.name, "${it.javaClass.simpleName}: ${it.message}", false) }
        )
    }
}

class DeterministicDispatcher(private val tools: AgentToolRegistry) {
    fun execute(step: ExecutionStep): StepRecord {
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
