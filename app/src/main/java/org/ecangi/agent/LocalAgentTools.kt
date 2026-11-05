package org.ecangi.agent

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.Instant

data class ToolCall(val name: String, val input: String)
data class ToolOutcome(val name: String, val output: String, val success: Boolean)

interface LocalAgentTool {
    val name: String
    val description: String
    fun run(input: String): String
}

class ClockTool : LocalAgentTool {
    override val name = "clock"
    override val description = "Read the current UTC date and time"
    override fun run(input: String): String = Instant.now().toString()
}

class LocalNotesTool(private val context: Context) : LocalAgentTool {
    override val name = "notes"
    override val description = "Store or read local notes; JSON input: {\"action\":\"save\",\"text\":\"...\"} or {\"action\":\"read\"}"
    private val file: File get() = File(context.filesDir, "ignacio-agent-notes.json")
    override fun run(input: String): String {
        val args = JSONObject(input)
        return when (args.getString("action")) {
            "save" -> {
                val text = args.getString("text").trim()
                require(text.isNotEmpty() && text.length <= 4000) { "Note must be 1-4000 characters" }
                val notes = readNotes()
                require(notes.length() < 200) { "Notes capacity reached" }
                notes.put(JSONObject().put("createdAt", Instant.now().toString()).put("text", text))
                val temp = File(context.filesDir, "ignacio-agent-notes.tmp")
                temp.writeText(notes.toString())
                check(temp.renameTo(file)) { "Unable to save notes" }
                "Saved local note. Total: ${notes.length()}"
            }
            "read" -> readNotes().toString().take(12000)
            else -> error("Unsupported notes action")
        }
    }
    private fun readNotes(): JSONArray =
        if (file.exists()) JSONArray(file.readText()) else JSONArray()
}

class AgentToolRegistry(tools: List<LocalAgentTool>) {
    private val available = tools.associateBy { it.name }
    fun descriptions(): String = available.values.joinToString("\n") { "${it.name}: ${it.description}" }
    fun invoke(call: ToolCall): ToolOutcome {
        val tool = available[call.name] ?: return ToolOutcome(call.name, "Unknown tool", false)
        return runCatching { tool.run(call.input) }
            .fold({ ToolOutcome(call.name, it, true) }, { ToolOutcome(call.name, it.message ?: "Tool error", false) })
    }
}
