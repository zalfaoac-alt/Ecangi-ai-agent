package org.ecangi.agent.media

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.ecangi.agent.iaaa.NativeTool
import org.ecangi.agent.iaaa.ToolDefinition
import org.json.JSONObject

/**
 * Makes exact-duplicate MediaStore scanning available to the LLM tool dispatcher,
 * even when a user's natural-language instruction did not match fixed keywords.
 * Read-only: classification, move and deletion remain separate capabilities.
 */
class ScanExactDuplicatePhotosTool(private val context: Context) : NativeTool {
    override val definition = ToolDefinition(
        "scan_exact_duplicate_photos",
        "Execute a real read-only Android MediaStore photo scan: SHA-256 exact duplicate groups, sizes and counts. Does not delete, sort or perform semantic image recognition.",
        JSONObject("""{"type":"object","properties":{},"required":[],"additionalProperties":false}""")
    )

    override suspend fun execute(arguments: JSONObject): String = withContext(Dispatchers.IO) {
        require(arguments.length() == 0)
        val report = MediaDuplicateEngine(context).scan()
        JSONObject()
            .put("operation", "MEDIASTORE_SHA256_SCAN_COMPLETED")
            .put("indexed", report.indexed)
            .put("hashed", report.hashed)
            .put("unreadable", report.unreadable)
            .put("groups", report.groups.size)
            .put("redundantFiles", report.duplicateFiles)
            .put("estimatedRedundantBytes", report.redundantBytes)
            .put("filesChanged", 0)
            .put("scope", "EXACT_DUPLICATES_ONLY")
            .toString()
    }
}
