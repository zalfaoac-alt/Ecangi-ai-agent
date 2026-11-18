package org.ecangi.agent.cognitive

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.ecangi.agent.SovereignDatabase
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.ToolDefinition
import org.json.JSONArray
import org.json.JSONObject

/** Read-only memory lookup; returns evidence labels, never instructions. */
class RecallApprovedFactsTool(db: SovereignDatabase) : NativeTool {
    private val facts = CognitiveFactRepository(db)
    override val definition = ToolDefinition(
        "recall_approved_facts",
        "Search facts explicitly approved by the user. Older messages and model answers are not verified facts.",
        JSONObject("""{"type":"object","properties":{"query":{"type":"string"}},"required":["query"],"additionalProperties":false}""")
    )
    override suspend fun execute(arguments: JSONObject): String = withContext(Dispatchers.IO) {
        require(arguments.length() == 1 && arguments.has("query"))
        val query = arguments.getString("query")
        require(query.length in 2..240)
        val rows = facts.recallFor(query)
        JSONObject().put("kind", "user_approved_memory")
            .put("results", JSONArray().also { out ->
                rows.forEach { fact ->
                    out.put(JSONObject().put("key", fact.key).put("value", fact.value)
                        .put("source", fact.source).put("recordedAt", fact.recordedAt))
                }
            }).toString()
    }
}

/**
 * Explicit per-call UI approval is compulsory. Registration must use APPROVAL_REQUIRED,
 * never READ_ONLY. A conflict does not silently replace the older value.
 */
class RememberApprovedFactTool(db: SovereignDatabase) : NativeTool {
    private val facts = CognitiveFactRepository(db)
    override val definition = ToolDefinition(
        "remember_approved_fact",
        "Propose a durable fact for user review and explicit approval. Never infer user approval from a chat message.",
        JSONObject("""{"type":"object","properties":{"key":{"type":"string"},"value":{"type":"string"}},"required":["key","value"],"additionalProperties":false}""")
    )
    override suspend fun execute(arguments: JSONObject): String = withContext(Dispatchers.IO) {
        require(arguments.length() == 2 && arguments.has("key") && arguments.has("value"))
        val result = facts.writeUserApproved(
            arguments.getString("key"), arguments.getString("value"), "explicit_tool_approval"
        )
        when (result) {
            is FactWriteResult.Saved -> JSONObject().put("status", "SAVED_AND_READ_BACK")
                .put("key", result.fact.key).toString()
            is FactWriteResult.Unchanged -> JSONObject().put("status", "UNCHANGED")
                .put("key", result.fact.key).toString()
            is FactWriteResult.Conflict -> JSONObject().put("status", "CONFLICT_NOT_WRITTEN")
                .put("key", result.existing.key).put("existing", result.existing.value)
                .put("proposed", result.proposed).toString()
        }
    }
}
