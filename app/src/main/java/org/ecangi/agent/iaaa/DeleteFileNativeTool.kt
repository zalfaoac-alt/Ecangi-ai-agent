package org.ecangi.agent.iaaa

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

/** Deletes only Ignacio-owned text outputs, never arbitrary device documents. */
class DeleteFileNativeTool(context: Context) : NativeTool {
    private val root = File(context.applicationContext.filesDir, "agent_outputs")
    override val definition = ToolDefinition(
        "delete_saved_file",
        "Delete an Ignacio-generated private text file by name. Requires explicit per-file approval.",
        JSONObject("""{"type":"object","properties":{"filename":{"type":"string"}},"required":["filename"],"additionalProperties":false}""")
    )

    override suspend fun execute(arguments: JSONObject): String = withContext(Dispatchers.IO) {
        require(arguments.length() == 1 && arguments.has("filename"))
        val name = arguments.getString("filename")
        require(Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,79}\\.txt").matches(name))
        val directory = root.canonicalFile
        val target = File(directory, name).canonicalFile
        require(target.parentFile == directory && target.isFile && !target.isDirectory) {
            "File missing or outside Ignacio output directory"
        }
        check(target.delete()) { "File deletion failed" }
        JSONObject().put("deleted", true).put("filename", name).toString()
    }
}
