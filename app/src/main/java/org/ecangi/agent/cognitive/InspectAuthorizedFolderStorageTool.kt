package org.ecangi.agent.cognitive

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.ToolDefinition
import org.json.JSONArray
import org.json.JSONObject

class InspectAuthorizedFolderStorageTool(context: Context) : NativeTool {
    private val bridge = AuthorizedFolderBridge(context)
    override val definition = ToolDefinition(
        "inspect_authorized_folder_storage",
        "Inspect sizes and largest files in the owner-selected Android SAF folder " +
            "(up to 500 records, recursion depth 4). Read-only.",
        JSONObject("""{"type":"object","properties":{"top_items":{"type":"integer","minimum":1,"maximum":100}},"required":[],"additionalProperties":false}""")
    )
    override suspend fun execute(arguments: JSONObject): String = withContext(Dispatchers.IO) {
        require(arguments.length() <= 1)
        val top = arguments.optInt("top_items", 40)
        require(top in 1..100)
        val listing = bridge.list(maxFiles = 500, maxDepth = 4)
        val docs = listing.files.filterNot { it.optBoolean("isDirectory") }
        val valid = docs.filter { it.optLong("bytes", -1L) >= 0L }
        val sorted = valid.sortedByDescending { it.optLong("bytes", 0L) }.take(top)
        JSONObject().put("status", "SAF_READ_ONLY_INSPECTION")
            .put("scanned", listing.files.size)
            .put("truncated", listing.truncated)
            .put("aggregateKnownBytes", valid.sumOf { it.optLong("bytes", 0L) })
            .put("unknownSizeCount", docs.size - valid.size)
            .put("largestFiles", JSONArray().also { ar ->
                sorted.forEach { item -> ar.put(item) }
            })
            .put("note", "Only the user-selected folder and visible metadata; size alone " +
                "does not prove a file is expendable.")
            .toString()
    }
}
