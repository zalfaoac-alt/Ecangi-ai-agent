package org.ecangi.agent.iaaa

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

/** Read-only access to UTF-8 text files in the agent's private output directory. */
class ReadFileNativeTool(context: Context) : NativeTool {
    private val root = File(context.applicationContext.filesDir, "agent_outputs")
    override val definition = ToolDefinition("read_saved_file",
        "Read an existing UTF-8 text file saved by Ignacio in private app storage.",
        JSONObject("""{"type":"object","properties":{"filename":{"type":"string"}},"required":["filename"],"additionalProperties":false}"""))
    override suspend fun execute(arguments: JSONObject): String = withContext(Dispatchers.IO) {
        require(arguments.length() == 1 && arguments.has("filename"))
        val name = arguments.getString("filename")
        require(Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,79}\\.txt").matches(name))
        val directory = root.canonicalFile
        val target = File(directory, name).canonicalFile
        require(target.parentFile == directory && target.isFile && !target.isDirectory)
        require(target.length() <= 256_000)
        JSONObject().put("filename", name).put("content", target.readText(Charsets.UTF_8)).toString()
    }
}
