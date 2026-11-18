package org.ecangi.agent.cognitive

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.ecangi.agent.SovereignDatabase
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.ToolDefinition
import org.json.JSONArray
import org.json.JSONObject

/** Explicit approval is mandatory: sends selected approved facts to Google Gemini. */
class IndexApprovedSemanticMemoryTool(
    private val context: Context,
    private val db: SovereignDatabase
) : NativeTool {
    override val definition = ToolDefinition(
        "index_approved_semantic_memory",
        "After user approval and semantic-cloud opt-in, submit up to FOUR recent user-approved facts to Google Gemini Embeddings and persist their returned vectors locally. External transfer can incur provider charges. Never call on unapproved chat data.",
        JSONObject("""{"type":"object","properties":{"limit":{"type":"integer","minimum":1,"maximum":4}},"additionalProperties":false}""")
    )

    override suspend fun execute(arguments: JSONObject): String = withContext(Dispatchers.IO) {
        require(arguments.length() == 0 || (arguments.length() == 1 && arguments.has("limit")))
        val limit = arguments.optInt("limit", 2)
        require(limit in 1..4)
        check(SemanticCloudConsent.enabled(context)) { "SEMANTIC_CLOUD_OPT_IN_REQUIRED" }

        val facts = CognitiveFactRepository(db).recentlyApproved(limit)
        val semantic = GeminiSemanticMemory(context, db)
        var indexed = 0
        var failed = 0
        val details = JSONArray()
        for (fact in facts) {
            val status = try {
                val receipt = semantic.indexApprovedFact(fact.key)
                indexed++
                receipt
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                failed++
                "NOT_INDEXED:" + e.javaClass.simpleName
            }
            details.put(JSONObject().put("key", fact.key).put("status", status))
        }
        JSONObject()
            .put("status", when {
                facts.isEmpty() -> "NO_APPROVED_FACTS"
                failed == 0 -> "INDEXED_AND_READ_BACK"
                else -> "PARTIAL_INDEXING_UNVERIFIED"
            })
            .put("approvedFactsInspected", facts.size)
            .put("indexedOrAlreadyPresent", indexed)
            .put("failed", failed)
            .put("model", GeminiSemanticMemory.MODEL)
            .put("details", details)
            .toString()
    }
}

/** Local diagnostics without sending any content to an external provider. */
class InspectSemanticMemoryTool(
    private val context: Context,
    private val db: SovereignDatabase
) : NativeTool {
    override val definition = ToolDefinition(
        "inspect_semantic_memory",
        "Read-only local diagnostic: semantic opt-in, vector count, model and dimensions. No API request or sensitive content transfer.",
        JSONObject("""{"type":"object","properties":{},"additionalProperties":false}""")
    )

    override suspend fun execute(arguments: JSONObject): String = withContext(Dispatchers.IO) {
        require(arguments.length() == 0)
        val rows = db.dao().recentSemanticVectors(256)
        JSONObject().put("optedIn", SemanticCloudConsent.enabled(context))
            .put("vectorsWithinInspectionWindow", rows.size)
            .put("windowTruncated", rows.size == 256)
            .put("validModelVectors", rows.count {
                it.model == GeminiSemanticMemory.MODEL && it.dimensions == 768 &&
                    it.vector.size == 768 * 4
            })
            .put("model", GeminiSemanticMemory.MODEL)
            .toString()
    }
}
